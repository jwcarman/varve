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
package org.jwcarman.varve.openai;

import com.openai.errors.OpenAIException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseErrorEvent;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseStreamEvent;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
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
import org.jwcarman.varve.spi.VendorProperties;

/**
 * OpenAI's Responses API. Unlike chat completions it gives the model back its own private
 * reasoning, for as long as a turn lasts. Nothing is ever kept by OpenAI.
 */
public final class OpenAiResponsesProvider implements InferenceProvider, AutoCloseable {

  private final OpenAiProviderConfig.Connection connection;
  private final String vendor;
  private final Map<String, String> properties;
  private final ObservationRegistry observations;
  private final Optional<String> url;

  OpenAiResponsesProvider(
      OpenAiProviderConfig.Connection connection,
      String vendor,
      Map<String, String> properties,
      ObservationRegistry observations) {
    this.connection = connection;
    this.vendor = vendor;
    this.properties = properties;
    this.observations = observations;
    this.url = connection.url();
  }

  /** Whoever wants one says what is special about it, and nothing else. */
  public static OpenAiResponsesProvider of(Customizer<OpenAiResponsesProviderConfig> customizer) {
    return of(List.of(customizer));
  }

  /** In order, so that a later one may change what an earlier one said. */
  public static OpenAiResponsesProvider of(
      List<Customizer<OpenAiResponsesProviderConfig>> customizers) {
    var config = new OpenAiResponsesProviderConfig();
    customizers.forEach(customizer -> customizer.customize(config));
    return config.build();
  }

  @Override
  public String vendor() {
    return vendor;
  }

  @Override
  public void validate(InferenceOptions options) {
    OpenAiSettings.responses(VendorProperties.merged(properties, options));
    OpenAiSettings.check(options.properties(), OpenAiSettings::responses, vendor);
  }

  /** Leaves a client it was given alone. */
  @Override
  public void close() {
    connection.close();
  }

  private OpenAiSettings settings(InferenceOptions options) {
    return OpenAiSettings.responses(VendorProperties.merged(properties, options));
  }

  private InferenceObservation observation(InferenceOptions options, OpenAiSettings settings) {
    var seen = settings.observation(vendor, options, "responses");
    url.ifPresent(seen::server);
    return seen;
  }

  @Override
  public InferenceResult infer(InferenceContext context, InferenceOptions options) {
    var settings = settings(options);
    var params = new ResponsesRequests(vendor, settings).params(context, options);
    var seen = observation(options, settings);
    return seen.observe(
        observations,
        () -> {
          try {
            return read(connection.client().responses().create(params), options, seen);
          } catch (OpenAIException e) {
            seen.errorType(OpenAiFailures.type(e));
            return OpenAiFailures.of(e, Usage.unreported(options.model()));
          }
        });
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var settings = settings(options);
    var params = new ResponsesRequests(vendor, settings).params(context, options);
    var seen = observation(options, settings).streamed();
    var heard = new Heard(narrator, seen);
    return seen.observe(
        observations,
        () -> {
          try (var stream = connection.client().responses().createStreaming(params)) {
            stream.stream().forEach(heard::event);
          } catch (OpenAIException e) {
            // Whatever goes wrong once the whole answer is here no longer matters.
            if (heard.whole.isEmpty()) {
              seen.errorType(OpenAiFailures.type(e));
              return OpenAiFailures.of(e, Usage.unreported(options.model()));
            }
          }
          return heard
              .whole
              .map(response -> read(response, options, seen))
              .orElseGet(() -> heard.cutOff(Usage.unreported(options.model())));
        });
  }

  private InferenceResult read(
      Response response, InferenceOptions options, InferenceObservation seen) {
    ResponsesResults.tell(seen, response);
    return new ResponsesResults(vendor).read(response, options.model());
  }

  /** Unlike chat completions, the end repeats everything that came before it. */
  private static final class Heard {

    private final InferenceNarrator narrator;
    private final InferenceObservation seen;
    private Optional<Response> whole = Optional.empty();
    private Optional<ResponseErrorEvent> error = Optional.empty();

    Heard(InferenceNarrator narrator, InferenceObservation seen) {
      this.narrator = narrator;
      this.seen = seen;
    }

    void event(ResponseStreamEvent event) {
      if (saysSomething(event)) {
        seen.chunk();
      }
      event.outputTextDelta().ifPresent(it -> tell(it.delta(), narrator::text));
      event.reasoningSummaryTextDelta().ifPresent(it -> tell(it.delta(), narrator::thinking));
      event.reasoningTextDelta().ifPresent(it -> tell(it.delta(), narrator::thinking));
      error = event.error().or(() -> error);
      whole =
          Stream.of(
                  event.completed().flatMap(it -> it.response()),
                  event.failed().flatMap(it -> it.response()),
                  event.incomplete().flatMap(it -> it.response()))
              .flatMap(Optional::stream)
              .findFirst()
              .or(() -> whole);
    }

    /** What cannot be read is no reason to fail, since this is only to measure it. */
    private static boolean saysSomething(ResponseStreamEvent event) {
      try {
        return Stream.of(
                event.outputTextDelta().flatMap(it -> it.delta()),
                event.reasoningSummaryTextDelta().flatMap(it -> it.delta()),
                event.reasoningTextDelta().flatMap(it -> it.delta()),
                event.refusalDelta().flatMap(it -> it.delta()),
                event.functionCallArgumentsDelta().flatMap(it -> it.delta()),
                // The name of a tool comes first, and hidden thoughts all at once at their end.
                event
                    .outputItemAdded()
                    .flatMap(it -> it.item())
                    .flatMap(ResponseOutputItem::functionCall)
                    .flatMap(it -> it.name()),
                event
                    .outputItemDone()
                    .flatMap(it -> it.item())
                    .flatMap(ResponseOutputItem::reasoning)
                    .flatMap(it -> it.encryptedContent()))
            .flatMap(Optional::stream)
            .anyMatch(it -> !it.isEmpty());
      } catch (OpenAIInvalidDataException _) {
        return false;
      }
    }

    private static void tell(Optional<String> piece, Consumer<String> who) {
      piece.filter(it -> !it.isEmpty()).ifPresent(who);
    }

    InferenceResult cutOff(Usage usage) {
      error.flatMap(it -> it.code()).ifPresent(seen::errorType);
      return error
          .map(it -> OpenAiFailures.of(it.code().orElse("unknown"), it.message().orElse(""), usage))
          .orElseGet(
              () -> new Failure(Kind.UNKNOWN, "the connection ended before the answer did", usage));
    }
  }
}
