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

import static org.jwcarman.varve.spi.Rendering.SHAPE_REMINDER;
import static org.jwcarman.varve.spi.Rendering.ambient;
import static org.jwcarman.varve.spi.Rendering.joined;
import static org.jwcarman.varve.spi.Rendering.known;
import static org.jwcarman.varve.spi.Rendering.written;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.Block.Commentary;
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
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;
import org.jwcarman.varve.spi.Rendering;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockruntime.model.CachePointBlock;
import software.amazon.awssdk.services.bedrockruntime.model.CachePointType;
import software.amazon.awssdk.services.bedrockruntime.model.CacheTTL;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.InferenceConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.OutputConfig;
import software.amazon.awssdk.services.bedrockruntime.model.OutputFormatType;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceTier;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.Tool;
import software.amazon.awssdk.services.bedrockruntime.model.ToolConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.ToolInputSchema;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultStatus;
import software.amazon.awssdk.services.bedrockruntime.model.ToolSpecification;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;

/** From what is asked to how Bedrock wants to be asked it. One for each request. */
final class ConverseRequests {

  /** Bedrock has no way to forbid a call, so the model is asked, and what it does is checked. */
  private static final String ANSWER_NOW = "Answer now, without calling a tool.";

  private static final String NOTHING = "(nothing)";
  private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_.:-]{1,64}");

  /**
   * A thought is only good after exactly what came before it when it was thought. Nothing here
   * changes that, but a caller may. Without this such a thought would be an error.
   */
  private static final Map<String, Object> DROP = Map.of("prefix_mismatch_behavior", "drop_block");

  private static final List<String> BETAS = List.of("thinking-binding-controls-2026-08-01");

  /** One message. Still open, because a marker or what is ambient may be added to its end. */
  private record Draft(ConversationRole role, List<ContentBlock> blocks) {

    /** Bedrock will not have a blank one. */
    void say(String text) {
      if (!text.isBlank()) {
        blocks.add(ContentBlock.fromText(text));
      }
    }

    /** Bedrock wants to be told something with a document, even if there is nothing to say. */
    Message message() {
      boolean silent = blocks.stream().noneMatch(it -> it.text() != null);
      if (blocks.isEmpty()) {
        say(NOTHING);
      } else if (silent && blocks.stream().anyMatch(it -> it.document() != null)) {
        blocks.addFirst(ContentBlock.fromText("(a document)"));
      }
      return Message.builder().role(role).content(blocks).build();
    }
  }

  private final InferenceContext context;
  private final InferenceOptions options;
  private final BedrockSettings settings;
  private final BedrockMedia media = new BedrockMedia();
  private final List<Draft> drafts = new ArrayList<>();
  private final List<Tool> tools;
  private final boolean mustAnswer;
  private final Optional<Schema> stated;
  private final Optional<Schema> enforced;

  ConverseRequests(InferenceContext context, InferenceOptions options, BedrockSettings settings) {
    this.context = context;
    this.options = options;
    this.settings = settings;
    this.tools = tools(context);
    this.mustAnswer =
        !tools.isEmpty()
            && (options.toolChoice() == ToolChoice.ANSWER || context.tools().isEmpty());
    // With an enforced shape, every other model that was tried made up an answer instead of calling
    // a tool, or wrote something that was not in that shape.
    boolean states = !tools.isEmpty() && !claude();
    this.stated = options.answerSchema().filter(_ -> states);
    this.enforced = options.answerSchema().filter(_ -> !states);
  }

  private boolean claude() {
    return options.model().contains("claude");
  }

  /** Whether the model is only told the shape of the answer. */
  boolean statesShape() {
    return stated.isPresent();
  }

  /** Whether a call would be against what was asked. */
  boolean mustAnswer() {
    return mustAnswer;
  }

  /** As they are, or if there are none any more, those that were called before. */
  private static List<Tool> tools(InferenceContext context) {
    if (!context.tools().isEmpty()) {
      return context.tools().stream()
          .map(it -> tool(it.name(), it.description(), it.arguments()))
          .toList();
    }
    // Bedrock turns away calls in the history if no tool is there now.
    return Stream.concat(context.history().stream(), Stream.of(context.activeTurn()))
        .flatMap(turn -> turn.exchanges().stream())
        .flatMap(exchange -> exchange.request().stream())
        .<String>mapMulti((it, names) -> {
          if (it instanceof ToolCall call) {
            names.accept(call.tool());
          }
        })
        .distinct()
        .map(it -> tool(it, "No longer available.", new Schema("{\"type\":\"object\"}")))
        .toList();
  }

  private static Tool tool(String name, String description, Schema arguments) {
    return Tool.fromToolSpec(
        ToolSpecification.builder()
            .name(name)
            .description(description)
            .inputSchema(ToolInputSchema.fromJson(Json.schema(arguments)))
            .build());
  }

  ConverseRequest request() {
    // On Claude tools come before this, whatever the order here, so they are remembered too.
    List<SystemContentBlock> system =
        new ArrayList<>(
            List.of(
                SystemContentBlock.fromText(
                    joined(context.instructions(), stated.map(Rendering::shape).orElse("")))));
    marker().map(SystemContentBlock::fromCachePoint).ifPresent(system::add);
    var request =
        ConverseRequest.builder().modelId(options.model()).system(system).messages(messages());
    if (!tools.isEmpty()) {
      var configuration = ToolConfiguration.builder().tools(tools);
      if (options.toolChoice() == ToolChoice.REQUIRED && !mustAnswer) {
        configuration.toolChoice(it -> it.any(_ -> {}));
      }
      request.toolConfig(configuration.build());
    }
    if (options.maxOutputTokens().isPresent()
        || settings.temperature().isPresent()
        || settings.topP().isPresent()) {
      var inference = InferenceConfiguration.builder();
      options.maxOutputTokens().ifPresent(inference::maxTokens);
      settings.temperature().ifPresent(inference::temperature);
      settings.topP().ifPresent(inference::topP);
      request.inferenceConfig(inference.build());
    }
    if (enforced.isPresent() || settings.effort().isPresent()) {
      var output = OutputConfig.builder();
      settings.effort().ifPresent(it -> output.effort(sent(it)));
      enforced.ifPresent(schema ->
          output.textFormat(format ->
              format
                  .type(OutputFormatType.JSON_SCHEMA)
                  .structure(it ->
                      it.jsonSchema(json -> json.name("answer").schema(Json.closed(schema))))));
      request.outputConfig(output.build());
    }
    settings
        .serviceTier()
        .ifPresent(it -> request.serviceTier(ServiceTier.builder().type(sent(it)).build()));
    thinking().ifPresent(request::additionalModelRequestFields);
    return request.build();
  }

  private static String sent(Enum<?> value) {
    return value.name().toLowerCase(Locale.ROOT);
  }

  private Optional<CachePointBlock> marker() {
    var point = CachePointBlock.builder().type(CachePointType.DEFAULT);
    return switch (settings.cacheTtl()) {
      case DISABLED -> Optional.empty();
      // It is what everyone does unless told, and some models will not be told.
      case FIVE_MINUTES -> Optional.of(point.build());
      case ONE_HOUR -> Optional.of(point.ttl(CacheTTL.VALUE_1_H).build());
    };
  }

  /** For Claude alone. Any other model would turn it away. */
  private Optional<Document> thinking() {
    if (settings.thinking().isPresent()) {
      return Optional.of(thinking(settings.thinking().get()));
    }
    // It thought without being asked to. Going on like that has to be asked for, since there is
    // no other way to say what to do with a thought that is no longer good.
    boolean thought =
        claude()
            && context.activeTurn().exchanges().stream()
                .flatMap(it -> it.request().stream())
                .anyMatch(it -> it instanceof VendorData data && thought(data).isPresent());
    return thought ? Optional.of(thinking(BedrockThinkingType.ADAPTIVE)) : Optional.empty();
  }

  private static Document thinking(BedrockThinkingType type) {
    Map<String, Object> thinking = new LinkedHashMap<>();
    thinking.put("type", sent(type));
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("thinking", thinking);
    if (type == BedrockThinkingType.ADAPTIVE) {
      thinking.put("block_binding", DROP);
      fields.put("anthropic_beta", BETAS);
    }
    return Json.document(fields);
  }

  private Optional<ContentBlock> thought(VendorData data) {
    return Thoughts.read(options.model(), data).map(ContentBlock::fromReasoningContent);
  }

  /** The one it is adding to, since Bedrock will not have two in a row from the same side. */
  private Draft from(ConversationRole role) {
    if (drafts.isEmpty() || drafts.getLast().role() != role) {
      drafts.add(new Draft(role, new ArrayList<>()));
    }
    return drafts.getLast();
  }

  private void mark(Draft draft) {
    if (!draft.blocks().isEmpty()) {
      marker().map(ContentBlock::fromCachePoint).ifPresent(draft.blocks()::add);
    }
  }

  /**
   * In the order of the strata, so that as much as possible has been seen before. Of the four
   * markers there may be, one is after the instructions. The others are where the next request will
   * still be the same: at the end of the history for the next turn, and at the end of the last two
   * steps for the next step.
   */
  private List<Message> messages() {
    if (!context.summaries().isEmpty()) {
      from(ConversationRole.USER).say(written("summary", context.summaries()));
    }
    context.history().forEach(this::over);
    if (!drafts.isEmpty()) {
      mark(drafts.getLast());
    }

    var active = context.activeTurn();
    var opening = from(ConversationRole.USER);
    opening.say(known(context));
    active.input().forEach(it -> add(opening, it));
    var notes = ambient(active).iterator();
    opening.say(notes.next());
    List<Draft> steps = new ArrayList<>(List.of(opening));
    for (var exchange : active.exchanges()) {
      ask(exchange, settings.remembersThoughts());
      steps.add(answer(exchange));
      steps.getLast().say(notes.next());
    }
    steps.subList(Math.max(0, steps.size() - 2), steps.size()).forEach(this::mark);
    if (mustAnswer) {
      steps.getLast().say(ANSWER_NOW);
    }
    if (statesShape()) {
      steps.getLast().say(SHAPE_REMINDER);
    }
    return drafts.stream().map(Draft::message).toList();
  }

  private void over(Turn turn) {
    var result = turn.result().orElseThrow();
    var opening = from(ConversationRole.USER);
    turn.input().forEach(it -> add(opening, it));
    for (var exchange : turn.exchanges()) {
      // Thoughts are left out once a turn is over: what was known then is no longer before them.
      ask(exchange, false);
      answer(exchange);
    }
    var ending = from(ConversationRole.ASSISTANT);
    if (result instanceof Result.Answered(var content)) {
      content.stream().filter(it -> !(it instanceof VendorData)).forEach(it -> add(ending, it));
    } else {
      ending.say("(" + Rendering.FAILED_TURN + ")");
    }
  }

  private void ask(Exchange exchange, boolean withThoughts) {
    var asking = from(ConversationRole.ASSISTANT);
    exchange.request().stream()
        .filter(it -> withThoughts || !(it instanceof VendorData))
        .forEach(it -> add(asking, it));
  }

  private Draft answer(Exchange exchange) {
    var answering = from(ConversationRole.USER);
    exchange.results().forEach(it -> answering.blocks().add(answered(it)));
    return answering;
  }

  private void add(Draft draft, Block block) {
    switch (block) {
      case Text(String text) -> draft.say(text);
      case Commentary(String text) -> draft.say(text);
      case Media it -> draft.blocks().add(media.shown(it));
      case ToolCall call ->
          draft
              .blocks()
              .add(
                  ContentBlock.fromToolUse(
                      ToolUseBlock.builder()
                          .toolUseId(id(call.id()))
                          .name(call.tool())
                          .input(arguments(call))
                          .build()));
      case VendorData data -> thought(data).ifPresent(draft.blocks()::add);
    }
  }

  /** Another vendor's may be too long, or have something in it that Bedrock does not allow. */
  private static String id(String id) {
    return ID.matcher(id).matches()
        ? id
        : UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString();
  }

  /** Another vendor's model may have written something that is not even JSON. */
  private static Document arguments(ToolCall call) {
    return Json.document(
        Json.object(call.arguments()).orElseGet(() -> Map.of("unreadable", call.arguments())));
  }

  private ContentBlock answered(ToolResult result) {
    var content =
        result.content().stream()
            .filter(it -> !(it instanceof Text(String text) && text.isBlank()))
            .map(this::output)
            .toList();
    return ContentBlock.fromToolResult(
        ToolResultBlock.builder()
            .toolUseId(id(result.callId()))
            .content(
                content.isEmpty() ? List.of(ToolResultContentBlock.fromText(NOTHING)) : content)
            .status(result.failed() ? ToolResultStatus.ERROR : ToolResultStatus.SUCCESS)
            .build());
  }

  private ToolResultContentBlock output(ToolResultContent content) {
    return switch (content) {
      case Text(String text) -> ToolResultContentBlock.fromText(text);
      case Media it -> {
        var shown = media.shown(it);
        if (shown.image() != null) {
          yield ToolResultContentBlock.fromImage(shown.image());
        }
        yield shown.document() == null
            ? ToolResultContentBlock.fromText(shown.text())
            : ToolResultContentBlock.fromDocument(shown.document());
      }
    };
  }
}
