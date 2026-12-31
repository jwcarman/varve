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

import com.openai.core.JsonString;
import com.openai.errors.OpenAIException;
import com.openai.helpers.ChatCompletionAccumulator;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionStreamOptions;
import com.openai.models.completions.CompletionUsage;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import org.jwcarman.varve.spi.VendorProperties;

/** OpenAI's chat completions, which many other servers speak too. */
public final class OpenAiChatProvider implements InferenceProvider, AutoCloseable {

  /** Where servers that send a model's thinking put it. OpenAI itself does not send it. */
  private static final List<String> THINKING = List.of("reasoning_content", "reasoning");

  private final OpenAiProviderConfig.Connection connection;
  private final String vendor;
  private final boolean shapeInInstructions;
  private final Map<String, String> properties;

  OpenAiChatProvider(
      OpenAiProviderConfig.Connection connection,
      String vendor,
      boolean shapeInInstructions,
      Map<String, String> properties) {
    this.connection = connection;
    this.vendor = vendor;
    this.shapeInInstructions = shapeInInstructions;
    this.properties = properties;
  }

  /** Whoever wants one says what is special about it, and nothing else. */
  public static OpenAiChatProvider of(Customizer<OpenAiChatProviderConfig> customizer) {
    return of(List.of(customizer));
  }

  /** In order, so that a later one may change what an earlier one said. */
  public static OpenAiChatProvider of(List<Customizer<OpenAiChatProviderConfig>> customizers) {
    var config = new OpenAiChatProviderConfig();
    customizers.forEach(customizer -> customizer.customize(config));
    return config.build();
  }

  @Override
  public String vendor() {
    return vendor;
  }

  @Override
  public void validate(InferenceOptions options) {
    // Together, since what one of them says may only be possible without the other.
    OpenAiSettings.chat(VendorProperties.merged(properties, options));
    OpenAiSettings.check(options.properties(), OpenAiSettings::chat, vendor);
  }

  /** Leaves a client it was given alone. */
  @Override
  public void close() {
    connection.close();
  }

  @Override
  public InferenceResult infer(InferenceContext context, InferenceOptions options) {
    var params = params(context, options).build();
    try {
      return ChatResults.read(
          connection.client().chat().completions().create(params),
          options.model(),
          statesShape(context, options));
    } catch (OpenAIException e) {
      return OpenAiFailures.of(e, Usage.unreported(options.model()));
    }
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var params =
        params(context, options)
            .streamOptions(ChatCompletionStreamOptions.builder().includeUsage(true).build())
            .build();
    boolean statesShape = statesShape(context, options);
    var heard = new Heard(statesShape ? Rendering.unfenced(narrator) : narrator);
    try (var stream = connection.client().chat().completions().createStreaming(params)) {
      stream.stream().forEach(heard::chunk);
      return heard
          .whole()
          .map(completion -> ChatResults.read(completion, options.model(), statesShape))
          .orElseGet(() ->
              new Failure(
                  Kind.UNKNOWN,
                  "the connection ended before the answer did",
                  heard.usage(options.model())));
    } catch (OpenAIException e) {
      return OpenAiFailures.of(e, heard.usage(options.model()));
    }
  }

  private ChatCompletionCreateParams.Builder params(
      InferenceContext context, InferenceOptions options) {
    var settings = OpenAiSettings.chat(VendorProperties.merged(properties, options));
    return ChatRequests.params(context, options, statesShape(context, options), settings);
  }

  /** Without tools there is nothing that enforcing it could get in the way of. */
  private boolean statesShape(InferenceContext context, InferenceOptions options) {
    return shapeInInstructions && options.answerSchema().isPresent() && !context.tools().isEmpty();
  }

  /** Puts the pieces back together. */
  private static final class Heard {

    private final InferenceNarrator narrator;
    private final ChatCompletionAccumulator pieces = ChatCompletionAccumulator.create();
    private Optional<CompletionUsage> usage = Optional.empty();
    private Optional<String> model = Optional.empty();
    private boolean finished;

    Heard(InferenceNarrator narrator) {
      this.narrator = narrator;
    }

    /**
     * OpenAI sends the usage last and alone. Others send it with the last words, or twice, or
     * repeat the end, and the SDK would stop listening too soon. So it is kept apart.
     */
    void chunk(ChatCompletionChunk arrived) {
      var chunk = readable(arrived);
      usage = chunk._usage().asKnown().or(() -> usage);
      model = chunk._model().asString().filter(it -> !it.isBlank()).or(() -> model);
      if (finished || chunk.choicesOrThrow().isEmpty()) {
        return;
      }
      pieces.accumulate(chunk.toBuilder().usage(Optional.<CompletionUsage>empty()).build());
      finished = chunk.choicesOrThrow().stream().allMatch(it -> it.finishReason().isPresent());
      chunk.choicesOrThrow().stream()
          .filter(it -> it.indexOrThrow() == 0)
          .forEach(it -> tell(it.deltaOrThrow()));
    }

    /** The SDK can only put strings back together. What was thought is told, and then left out. */
    private ChatCompletionChunk readable(ChatCompletionChunk chunk) {
      if (chunk.choicesOrThrow().stream()
          .noneMatch(it -> Said.inParts(it.deltaOrThrow()._content()))) {
        return chunk;
      }
      return chunk.toBuilder()
          .choices(chunk.choicesOrThrow().stream().map(this::readable).toList())
          .build();
    }

    private ChatCompletionChunk.Choice readable(ChatCompletionChunk.Choice choice) {
      var delta = choice.deltaOrThrow();
      if (!Said.inParts(delta._content())) {
        return choice;
      }
      var said = Said.of(delta._content());
      if (choice.indexOrThrow() == 0 && !said.thought().isEmpty()) {
        narrator.thinking(said.thought());
      }
      return choice.toBuilder().delta(delta.toBuilder().content(said.text()).build()).build();
    }

    private void tell(ChatCompletionChunk.Choice.Delta delta) {
      for (String field : THINKING) {
        if (delta._allProperties().get(field) instanceof JsonString thought
            && !thought.value().isEmpty()) {
          narrator.thinking(thought.value());
        }
      }
      delta.content().filter(it -> !it.isEmpty()).ifPresent(narrator::text);
    }

    /** As much as was said of it, which is worth knowing even if there is no answer. */
    Usage usage(String asked) {
      return ChatResults.usage(usage, model.orElse(asked));
    }

    /** Nothing, if it was cut off. */
    Optional<ChatCompletion> whole() {
      if (!finished) {
        return Optional.empty();
      }
      var whole = pieces.chatCompletion();
      return Optional.of(usage.map(it -> whole.toBuilder().usage(it).build()).orElse(whole));
    }
  }
}
