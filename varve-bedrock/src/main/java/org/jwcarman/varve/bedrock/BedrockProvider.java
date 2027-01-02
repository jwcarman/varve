/*
 * Copyright © 2026 James Carman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jwcarman.varve.bedrock;

import io.micrometer.observation.ObservationRegistry;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import org.jwcarman.varve.Customizer;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.Rendering;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;
import software.amazon.awssdk.services.bedrockruntime.endpoints.BedrockRuntimeEndpointProvider;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamResponseHandler;

/** Whatever models Amazon Bedrock has, through its Converse API. */
public final class BedrockProvider implements InferenceProvider, AutoCloseable {

  static final String VENDOR = "aws.bedrock";

  private final BedrockRuntimeAsyncClient client;
  private final boolean ours;
  private final Map<String, String> properties;
  private final ObservationRegistry observations;
  private final Optional<String> url;

  BedrockProvider(
      BedrockRuntimeAsyncClient client,
      boolean ours,
      Map<String, String> properties,
      ObservationRegistry observations) {
    this.client = client;
    this.ours = ours;
    this.properties = properties;
    this.observations = observations;
    this.url = url(client);
  }

  /** Where the client goes, if it is Amazon's and not one that somebody wrote. */
  private static Optional<String> url(BedrockRuntimeAsyncClient client) {
    try {
      return Optional.ofNullable(client.serviceClientConfiguration())
          .flatMap(it ->
              it.endpointOverride()
                  .or(() -> Optional.ofNullable(it.region()).map(BedrockProvider::usual)))
          .map(URI::toString);
    } catch (UnsupportedOperationException _) {
      return Optional.empty();
    }
  }

  private static URI usual(Region region) {
    return BedrockRuntimeEndpointProvider.defaultProvider()
        .resolveEndpoint(it -> it.region(region))
        .join()
        .endpointUrl()
        .toUri();
  }

  /** Whoever wants one says what is special about it, and nothing else. */
  public static BedrockProvider of(Customizer<BedrockProviderConfig> customizer) {
    return of(List.of(customizer));
  }

  /** In order, so that a later one may change what an earlier one said. */
  public static BedrockProvider of(List<Customizer<BedrockProviderConfig>> customizers) {
    var config = new BedrockProviderConfig();
    customizers.forEach(customizer -> customizer.customize(config));
    return config.build();
  }

  @Override
  public String vendor() {
    return VENDOR;
  }

  @Override
  public void validate(InferenceOptions options) {
    BedrockSettings.read(properties, options);
    BedrockSettings.warn(options.properties());
  }

  /** Leaves a client it was given alone. */
  @Override
  public void close() {
    if (ours) {
      client.close();
    }
  }

  @Override
  public InferenceResult infer(InferenceContext context, InferenceOptions options) {
    var settings = BedrockSettings.read(properties, options);
    var requests = new ConverseRequests(context, options, settings);
    var seen = observation(options, settings);
    return seen.observe(observations, () -> converse(requests, options.model(), seen));
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var settings = BedrockSettings.read(properties, options);
    var requests = new ConverseRequests(context, options, settings);
    var seen = observation(options, settings).streamed();
    var pieces = new Pieces(requests.statesShape() ? Rendering.unfenced(narrator) : narrator, seen);
    return seen.observe(observations, () -> stream(requests, options.model(), pieces, seen));
  }

  private InferenceObservation observation(InferenceOptions options, BedrockSettings settings) {
    var seen = settings.observation(options);
    url.ifPresent(seen::server);
    return seen;
  }

  private InferenceResult converse(
      ConverseRequests requests, String model, InferenceObservation seen) {
    if (Thread.currentThread().isInterrupted()) {
      return interrupted(Usage.unreported(model), seen);
    }
    var call = client.converse(requests.request());
    try {
      return read(call.get(), requests, model, seen);
    } catch (ExecutionException e) {
      return failed(e, Usage.unreported(model), seen);
    } catch (InterruptedException _) {
      call.cancel(true);
      return interrupted(Usage.unreported(model), seen);
    }
  }

  private InferenceResult stream(
      ConverseRequests requests, String model, Pieces pieces, InferenceObservation seen) {
    if (Thread.currentThread().isInterrupted()) {
      return interrupted(Usage.unreported(model), seen);
    }
    // Amazon's client has a thread of its own. Whoever listens should not have to know.
    var arrived = new LinkedBlockingQueue<Optional<ConverseStreamOutput>>();
    var call =
        client.converseStream(
            streaming(requests.request()),
            ConverseStreamResponseHandler.builder()
                .subscriber((ConverseStreamOutput it) -> arrived.add(Optional.of(it)))
                .build());
    call.whenComplete((_, _) -> arrived.add(Optional.empty()));
    try {
      while (!pieces.counted()) {
        var piece = arrived.take();
        if (piece.isEmpty()) {
          break;
        }
        pieces.hear(piece.get());
      }
      // Whatever goes wrong once the whole answer is here no longer matters.
      if (!pieces.finished()) {
        call.get();
        return new Failure(
            Kind.UNKNOWN,
            "the connection ended before the answer did",
            ConverseResults.usage(model, pieces.usage()));
      }
    } catch (ExecutionException e) {
      return failed(e, ConverseResults.usage(model, pieces.usage()), seen);
    } catch (InterruptedException _) {
      return interrupted(ConverseResults.usage(model, pieces.usage()), seen);
    } finally {
      // Whoever listens may have thrown, and then nobody wants the rest.
      if (!pieces.finished()) {
        call.cancel(true);
      }
    }
    return read(pieces.whole(), requests, model, seen);
  }

  private static InferenceResult read(
      ConverseResponse response,
      ConverseRequests requests,
      String model,
      InferenceObservation seen) {
    ConverseResults.tell(seen, response);
    return new ConverseResults(model, requests.mustAnswer(), requests.statesShape()).read(response);
  }

  private static Failure interrupted(Usage usage, InferenceObservation seen) {
    Thread.currentThread().interrupt();
    seen.errorType(InterruptedException.class.getName());
    seen.finishReason("interrupted");
    return new Failure(Kind.UNKNOWN, "interrupted while waiting", usage);
  }

  private static Failure failed(ExecutionException e, Usage usage, InferenceObservation seen) {
    Throwable why = e.getCause();
    while (why instanceof CompletionException && why.getCause() != null) {
      why = why.getCause();
    }
    // Amazon's client noticed first, and then nobody else can tell any more.
    if (why instanceof AbortedException) {
      return interrupted(usage, seen);
    }
    seen.errorType(BedrockFailures.name(why));
    return BedrockFailures.of(why, usage);
  }

  /** The same, but Amazon has another type for it. */
  private static ConverseStreamRequest streaming(ConverseRequest request) {
    return ConverseStreamRequest.builder()
        .modelId(request.modelId())
        .system(request.system())
        .messages(request.messages())
        .toolConfig(request.toolConfig())
        .inferenceConfig(request.inferenceConfig())
        .outputConfig(request.outputConfig())
        .serviceTier(request.serviceTier())
        .additionalModelRequestFields(request.additionalModelRequestFields())
        .build();
  }
}
