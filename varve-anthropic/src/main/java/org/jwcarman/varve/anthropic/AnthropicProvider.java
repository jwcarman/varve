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
package org.jwcarman.varve.anthropic;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.ClientOptions;
import com.anthropic.errors.AnthropicException;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.InputJsonDelta;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawContentBlockDelta;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.RedactedThinkingBlock;
import com.anthropic.models.messages.TextDelta;
import com.anthropic.models.messages.ThinkingDelta;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.services.blocking.MessageService;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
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

/** Anthropic's Messages API. */
public final class AnthropicProvider implements InferenceProvider, AutoCloseable {

  static final String VENDOR = "anthropic";

  private static final String BETA = "anthropic-beta";
  private static final String THOUGHTS_MAY_BE_DROPPED = "thinking-binding-controls-2026-08-01";

  private final AnthropicClient client;
  private final boolean ours;
  private final Map<String, String> properties;
  private final ObservationRegistry observations;
  private final Optional<String> url;

  AnthropicProvider(
      AnthropicClient client,
      boolean ours,
      Map<String, String> properties,
      ObservationRegistry observations) {
    this.client = client;
    this.ours = ours;
    this.properties = properties;
    this.observations = observations;
    this.url = url(client);
  }

  /** Where the client really goes, if it is Anthropic's and not one that somebody wrote. */
  private static Optional<String> url(AnthropicClient client) {
    var options = new AtomicReference<ClientOptions>();
    client.withOptions(it -> options.set(it.build()));
    return Optional.ofNullable(options.get()).map(ClientOptions::baseUrl);
  }

  /** Whoever wants one says what is special about it, and nothing else. */
  public static AnthropicProvider of(Customizer<AnthropicProviderConfig> customizer) {
    return of(List.of(customizer));
  }

  /** In order, so that a later one may change what an earlier one said. */
  public static AnthropicProvider of(List<Customizer<AnthropicProviderConfig>> customizers) {
    var config = new AnthropicProviderConfig();
    customizers.forEach(customizer -> customizer.customize(config));
    return config.build();
  }

  @Override
  public String vendor() {
    return VENDOR;
  }

  @Override
  public void validate(InferenceOptions options) {
    AnthropicSettings.read(properties, options);
    AnthropicSettings.warn(options.properties());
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
    var settings = AnthropicSettings.read(properties, options);
    var params = new MessagesRequests(settings).params(context, options);
    var seen = observation(options, settings);
    return seen.observe(
        observations,
        () -> {
          try {
            var message = messages(params).create(params);
            Thoughts.tellOfDropped(message, tookToolsAway(context, params));
            MessagesResults.tell(seen, message);
            return MessagesResults.read(message);
          } catch (AnthropicException e) {
            seen.errorType(AnthropicFailures.name(e));
            return AnthropicFailures.of(e, Usage.unreported(options.model()));
          }
        });
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var settings = AnthropicSettings.read(properties, options);
    var params = new MessagesRequests(settings).params(context, options);
    var seen = observation(options, settings).streamed();
    var heard = new Heard(narrator, seen, options.model(), tookToolsAway(context, params));
    return seen.observe(
        observations,
        () -> {
          try (var stream = messages(params).createStreaming(params)) {
            stream.stream().forEach(heard::event);
          } catch (AnthropicException e) {
            // Whatever goes wrong once the whole answer is here no longer matters.
            if (!heard.finished) {
              seen.errorType(AnthropicFailures.name(e));
              return AnthropicFailures.of(e, heard.count.usage());
            }
          }
          return heard
              .whole()
              .map(message -> {
                MessagesResults.tell(seen, message);
                return MessagesResults.read(message);
              })
              .orElseGet(() ->
                  new Failure(
                      Kind.UNKNOWN,
                      "the connection ended before the answer did",
                      heard.count.usage()));
        });
  }

  private InferenceObservation observation(InferenceOptions options, AnthropicSettings settings) {
    var seen = settings.observation(options);
    url.ifPresent(seen::server);
    return seen;
  }

  /** To make it answer. Then it is no surprise if its thoughts are dropped. */
  private static boolean tookToolsAway(InferenceContext context, MessageCreateParams params) {
    return !context.tools().isEmpty() && params.tools().isEmpty();
  }

  /** Said with the call, since this way it is added to any the client already sends. */
  private MessageService messages(MessageCreateParams params) {
    return MessagesRequests.mayDropThoughts(params)
        ? client.messages().withOptions(it -> it.putHeader(BETA, THOUGHTS_MAY_BE_DROPPED))
        : client.messages();
  }

  /** Puts the pieces back together. */
  private static final class Heard {

    private final InferenceNarrator narrator;
    private final InferenceObservation seen;
    private final MessageAccumulator pieces = MessageAccumulator.create();
    private final Count count;
    private final boolean tookToolsAway;
    private boolean finished;

    Heard(
        InferenceNarrator narrator,
        InferenceObservation seen,
        String asked,
        boolean tookToolsAway) {
      this.narrator = narrator;
      this.seen = seen;
      this.count = new Count(asked);
      this.tookToolsAway = tookToolsAway;
    }

    void event(RawMessageStreamEvent event) {
      if (saysSomething(event)) {
        seen.chunk();
      }
      event
          .messageStart()
          .ifPresent(it -> {
            count.began(it.message());
            MessagesResults.tell(seen, it.message());
            Thoughts.tellOfDropped(it.message(), tookToolsAway);
          });
      event.messageDelta().ifPresent(it -> count.now(it.usage()));
      pieces.accumulate(event);
      finished |= event.isMessageStop();
      event.contentBlockDelta().ifPresent(it -> tell(it.delta()));
    }

    private static boolean saysSomething(RawMessageStreamEvent event) {
      var block = event.contentBlockStart().map(it -> it.contentBlock());
      var delta = event.contentBlockDelta().map(it -> it.delta());
      return Stream.of(
              block.flatMap(it -> it.toolUse()).map(ToolUseBlock::name),
              block.flatMap(it -> it.redactedThinking()).map(RedactedThinkingBlock::data),
              delta.flatMap(RawContentBlockDelta::text).map(TextDelta::text),
              delta.flatMap(RawContentBlockDelta::thinking).map(ThinkingDelta::thinking),
              delta.flatMap(RawContentBlockDelta::inputJson).map(InputJsonDelta::partialJson))
          .flatMap(Optional::stream)
          .anyMatch(it -> !it.isEmpty());
    }

    private void tell(RawContentBlockDelta delta) {
      delta.text().map(TextDelta::text).filter(it -> !it.isEmpty()).ifPresent(narrator::text);
      delta
          .thinking()
          .map(ThinkingDelta::thinking)
          .filter(it -> !it.isEmpty())
          .ifPresent(narrator::thinking);
    }

    /** Nothing, if it was cut off. */
    Optional<Message> whole() {
      return finished ? Optional.of(pieces.message()) : Optional.empty();
    }
  }
}
