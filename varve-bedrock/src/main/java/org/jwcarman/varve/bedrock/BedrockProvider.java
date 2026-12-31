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
import org.jwcarman.varve.spi.Rendering;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamResponseHandler;

/** Whatever models Amazon Bedrock has, through its Converse API. */
public final class BedrockProvider implements InferenceProvider, AutoCloseable {

  static final String VENDOR = "aws.bedrock";

  private final BedrockRuntimeAsyncClient client;
  private final boolean ours;
  private final Map<String, String> properties;

  BedrockProvider(BedrockRuntimeAsyncClient client, boolean ours, Map<String, String> properties) {
    this.client = client;
    this.ours = ours;
    this.properties = properties;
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
    var requests = requests(context, options);
    var results =
        new ConverseResults(options.model(), requests.mustAnswer(), requests.statesShape());
    if (Thread.currentThread().isInterrupted()) {
      return interrupted(Usage.unreported(options.model()));
    }
    var call = client.converse(requests.request());
    try {
      return results.read(call.get());
    } catch (ExecutionException e) {
      return failed(e, Usage.unreported(options.model()));
    } catch (InterruptedException _) {
      call.cancel(true);
      return interrupted(Usage.unreported(options.model()));
    }
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var requests = requests(context, options);
    var results =
        new ConverseResults(options.model(), requests.mustAnswer(), requests.statesShape());
    if (Thread.currentThread().isInterrupted()) {
      return interrupted(Usage.unreported(options.model()));
    }
    var pieces = new Pieces(requests.statesShape() ? Rendering.unfenced(narrator) : narrator);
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
            ConverseResults.usage(options.model(), pieces.usage()));
      }
    } catch (ExecutionException e) {
      return failed(e, ConverseResults.usage(options.model(), pieces.usage()));
    } catch (InterruptedException _) {
      return interrupted(ConverseResults.usage(options.model(), pieces.usage()));
    } finally {
      // Whoever listens may have thrown, and then nobody wants the rest.
      if (!pieces.finished()) {
        call.cancel(true);
      }
    }
    return results.read(pieces.whole());
  }

  private ConverseRequests requests(InferenceContext context, InferenceOptions options) {
    return new ConverseRequests(context, options, BedrockSettings.read(properties, options));
  }

  private static Failure interrupted(Usage usage) {
    Thread.currentThread().interrupt();
    return new Failure(Kind.UNKNOWN, "interrupted while waiting", usage);
  }

  private static Failure failed(ExecutionException e, Usage usage) {
    Throwable why = e.getCause();
    while (why instanceof CompletionException && why.getCause() != null) {
      why = why.getCause();
    }
    // Amazon's client noticed first, and then nobody else can tell any more.
    return why instanceof AbortedException ? interrupted(usage) : BedrockFailures.of(why, usage);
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
