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
package org.jwcarman.varve.gemini;

import static org.jwcarman.varve.spi.Rendering.SHAPE_REMINDER;
import static org.jwcarman.varve.spi.Rendering.ambient;
import static org.jwcarman.varve.spi.Rendering.known;
import static org.jwcarman.varve.spi.Rendering.written;

import com.google.genai.gaos.models.interactions.Content;
import com.google.genai.gaos.models.interactions.CreateModelInteraction;
import com.google.genai.gaos.models.interactions.CreateModelInteractionResponseFormat;
import com.google.genai.gaos.models.interactions.Function;
import com.google.genai.gaos.models.interactions.FunctionCallStep;
import com.google.genai.gaos.models.interactions.FunctionResultStep;
import com.google.genai.gaos.models.interactions.FunctionResultStepResultUnion;
import com.google.genai.gaos.models.interactions.FunctionResultSubcontent;
import com.google.genai.gaos.models.interactions.GenerationConfig;
import com.google.genai.gaos.models.interactions.InteractionsInput;
import com.google.genai.gaos.models.interactions.ModelOutputStep;
import com.google.genai.gaos.models.interactions.ResponseFormat;
import com.google.genai.gaos.models.interactions.ServiceTier;
import com.google.genai.gaos.models.interactions.Step;
import com.google.genai.gaos.models.interactions.TextResponseFormat;
import com.google.genai.gaos.models.interactions.TextResponseFormatMimeType;
import com.google.genai.gaos.models.interactions.ThinkingLevel;
import com.google.genai.gaos.models.interactions.ThinkingSummaries;
import com.google.genai.gaos.models.interactions.Tool;
import com.google.genai.gaos.models.interactions.ToolChoiceType;
import com.google.genai.gaos.models.interactions.UserInputStep;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.InputContent;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.Exchange;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolChoice;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;
import org.jwcarman.varve.spi.Rendering;

/** From what is asked to how Gemini wants to be asked it. */
record GeminiRequests(GeminiSettings settings) {

  private static final String NOTHING = "(nothing)";

  /**
   * Whether the model is only told the shape of the answer. When it was enforced, it often went on
   * calling tools and never answered.
   */
  static boolean statesShape(InferenceContext context, InferenceOptions options) {
    return options.answerSchema().isPresent() && !context.tools().isEmpty();
  }

  CreateModelInteraction request(
      InferenceContext context, InferenceOptions options, boolean stream) {
    boolean states = statesShape(context, options);
    var request =
        CreateModelInteraction.builder()
            .model(options.model())
            // Everything is sent every time, so there is nothing for Google to keep.
            .store(false)
            .stream(stream)
            .systemInstruction(
                context.instructions()
                    + options
                        .answerSchema()
                        .filter(_ -> states)
                        .map(it -> "\n\n" + Rendering.shape(it))
                        .orElse(""))
            .input(InteractionsInput.ofStep(steps(context, states)));
    boolean hasTools = !context.tools().isEmpty();
    if (hasTools) {
      request.tools(context.tools().stream().<Tool>map(GeminiRequests::declared).toList());
    }
    options
        .answerSchema()
        .filter(_ -> !states)
        .map(GeminiRequests::shaped)
        .ifPresent(request::responseFormat);
    settings.serviceTier().map(it -> ServiceTier.of(sent(it))).ifPresent(request::serviceTier);
    generation(options, hasTools).ifPresent(request::generationConfig);
    return request.build();
  }

  private Optional<GenerationConfig> generation(InferenceOptions options, boolean hasTools) {
    var choice = choice(options.toolChoice(), hasTools);
    if (choice.isEmpty()
        && options.maxOutputTokens().isEmpty()
        && settings.thinkingLevel().isEmpty()
        && settings.thinkingSummaries().isEmpty()) {
      return Optional.empty();
    }
    var generation = GenerationConfig.builder();
    choice
        .map(com.google.genai.gaos.models.interactions.ToolChoice::of)
        .ifPresent(generation::toolChoice);
    options.maxOutputTokens().ifPresent(generation::maxOutputTokens);
    settings
        .thinkingLevel()
        .map(it -> ThinkingLevel.of(sent(it)))
        .ifPresent(generation::thinkingLevel);
    settings
        .thinkingSummaries()
        .map(it -> ThinkingSummaries.of(sent(it)))
        .ifPresent(generation::thinkingSummaries);
    return Optional.of(generation.build());
  }

  /** Whoever must answer is still shown the tools, so that the request begins as it did before. */
  private static Optional<ToolChoiceType> choice(ToolChoice choice, boolean hasTools) {
    return switch (choice) {
      case AUTO -> Optional.empty();
      case ANSWER -> hasTools ? Optional.of(ToolChoiceType.NONE) : Optional.empty();
      case REQUIRED -> Optional.of(ToolChoiceType.ANY);
    };
  }

  private static String sent(Enum<?> value) {
    return value.name().toLowerCase(Locale.ROOT);
  }

  private static Function declared(ToolDescriptor tool) {
    return Function.builder()
        .name(tool.name())
        .description(tool.description())
        .parameters(json(tool.arguments()))
        .build();
  }

  private static CreateModelInteractionResponseFormat shaped(Schema schema) {
    return CreateModelInteractionResponseFormat.of(
        ResponseFormat.of(
            TextResponseFormat.builder()
                .mimeType(TextResponseFormatMimeType.APPLICATION_JSON)
                .schema(json(schema))
                .build()));
  }

  private static Map<String, Object> json(Schema schema) {
    return Thoughts.object(schema.json())
        .orElseThrow(() -> new IllegalArgumentException("not a JSON Schema: " + schema.json()));
  }

  /**
   * In the order of the strata, so that as much as possible has been seen before. Gemini remembers
   * a beginning by itself.
   */
  private static List<Step> steps(InferenceContext context, boolean remind) {
    List<Step> steps = new ArrayList<>();
    input(steps, words(written("summary", context.summaries())));
    context.history().forEach(turn -> over(steps, turn));

    var active = context.activeTurn();
    var notes = ambient(active).iterator();
    List<Content> opening = new ArrayList<>(words(known(context)));
    opening.addAll(contents(active.input()));
    opening.addAll(words(notes.next()));
    var last = opening;
    for (var exchange : active.exchanges()) {
      input(steps, last);
      exchanged(steps, exchange);
      last = new ArrayList<>(words(notes.next()));
    }
    if (remind) {
      last.addAll(words(SHAPE_REMINDER));
    }
    input(steps, last);
    return steps;
  }

  private static void over(List<Step> steps, Turn turn) {
    var result = turn.result().orElseThrow();
    input(steps, contents(turn.input()));
    turn.exchanges().forEach(it -> exchanged(steps, it));
    said(
        steps,
        result instanceof Result.Answered(var answer)
            ? answer
            : List.of(new Text("(The previous attempt to answer did not complete.)")));
  }

  private static void input(List<Step> steps, List<Content> content) {
    if (!content.isEmpty()) {
      steps.add(UserInputStep.builder().content(content).build());
    }
  }

  private static List<Content> words(String text) {
    return text.isBlank() ? List.of() : List.of(GeminiMedia.words(text));
  }

  private static List<Content> contents(List<InputContent> input) {
    List<Content> contents = new ArrayList<>();
    for (var block : input) {
      switch (block) {
        case Text(String text) -> contents.addAll(words(text));
        case Media media ->
            contents.add(
                switch (GeminiMedia.shown(media)) {
                  case GeminiMedia.Shown.Image(var image) -> image;
                  case GeminiMedia.Shown.Document(var document) -> document;
                  case GeminiMedia.Shown.Words(var words) -> words;
                });
      }
    }
    return contents.isEmpty() ? words(NOTHING) : contents;
  }

  private static void exchanged(List<Step> steps, Exchange exchange) {
    said(steps, exchange.request());
    var tools = exchange.calls().stream().collect(Collectors.toMap(ToolCall::id, ToolCall::tool));
    exchange.results().forEach(it -> steps.add(answered(it, tools.get(it.callId()))));
  }

  /** Words next to each other are one step, as they were when the model said them. */
  private static void said(List<Step> steps, List<? extends Block> blocks) {
    List<Content> words = new ArrayList<>();
    for (var block : blocks) {
      switch (block) {
        case Text(String text) -> words.addAll(words(text));
        case Commentary(String text) -> words.addAll(words(text));
        case ToolCall call -> {
          output(steps, words);
          steps.add(called(call));
        }
        case VendorData data ->
            Thoughts.read(data)
                .ifPresent(thought -> {
                  output(steps, words);
                  steps.add(thought);
                });
        case Media _ -> throw new IllegalArgumentException("a model does not say pictures");
      }
    }
    output(steps, words);
  }

  private static void output(List<Step> steps, List<Content> words) {
    if (!words.isEmpty()) {
      steps.add(ModelOutputStep.builder().content(List.copyOf(words)).build());
      words.clear();
    }
  }

  /** Another vendor's model may have written something that is not even JSON. */
  private static FunctionCallStep called(ToolCall call) {
    return FunctionCallStep.builder()
        .id(call.id())
        .name(call.tool())
        .arguments(
            Thoughts.object(call.arguments())
                .orElseGet(() -> Map.of("unreadable", call.arguments())))
        .build();
  }

  private static FunctionResultStep answered(ToolResult result, String tool) {
    return FunctionResultStep.builder()
        .callId(result.callId())
        .name(tool)
        .isError(result.failed())
        .result(FunctionResultStepResultUnion.of(found(result.content())))
        .build();
  }

  private static List<FunctionResultSubcontent> found(List<ToolResultContent> content) {
    List<FunctionResultSubcontent> found = new ArrayList<>();
    for (var block : content) {
      switch (block) {
        case Text(String text) when text.isBlank() -> {
          // It says nothing.
        }
        case Text(String text) -> found.add(GeminiMedia.words(text));
        case Media media ->
            found.add(
                switch (GeminiMedia.shown(media)) {
                  case GeminiMedia.Shown.Image(var image) -> image;
                  case GeminiMedia.Shown.Document(var document) -> document;
                  case GeminiMedia.Shown.Words(var words) -> words;
                });
      }
    }
    return found.isEmpty() ? List.of(GeminiMedia.words(NOTHING)) : found;
  }
}
