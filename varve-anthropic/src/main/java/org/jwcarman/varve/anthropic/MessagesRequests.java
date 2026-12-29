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

import static org.jwcarman.varve.Rendering.ambient;
import static org.jwcarman.varve.Rendering.known;
import static org.jwcarman.varve.Rendering.written;

import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.ThinkingConfigBetweenTools;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import com.anthropic.models.messages.ThinkingConfigEnabled;
import com.anthropic.models.messages.ThinkingConfigParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolChoiceAny;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlockParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
import org.jwcarman.varve.ToolChoice;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;

/** From what is asked to how Anthropic wants to be asked it. */
record MessagesRequests(AnthropicSettings settings) {

  private static final String BINDING = "block_binding";

  /**
   * A thought is only good after exactly what came before it when it was thought. Nothing here
   * changes that, but a caller may, and so does taking the tools away from a model that must
   * answer. Without this such a thought would be an error.
   */
  private static final JsonValue DROP =
      JsonValue.from(Map.of("prefix_mismatch_behavior", "drop_block"));

  /** One message. Still open, because a marker or what is ambient may be added to its end. */
  private record Draft(MessageParam.Role role, List<ContentBlockParam> blocks) {

    static Draft user() {
      return new Draft(MessageParam.Role.USER, new ArrayList<>());
    }

    static Draft assistant() {
      return new Draft(MessageParam.Role.ASSISTANT, new ArrayList<>());
    }

    /** Anthropic will not have a blank one. */
    void say(String text) {
      if (!text.isBlank()) {
        blocks.add(ContentBlockParam.ofText(TextBlockParam.builder().text(text).build()));
      }
    }

    /** Remember everything up to here. A thought cannot be marked, but never comes last. */
    void mark(Optional<CacheControlEphemeral> marker) {
      if (marker.isPresent() && !blocks.isEmpty()) {
        blocks.set(blocks.size() - 1, marked(blocks.getLast(), marker.get()));
      }
    }

    private static ContentBlockParam marked(ContentBlockParam block, CacheControlEphemeral marker) {
      if (block.isText()) {
        return ContentBlockParam.ofText(block.asText().toBuilder().cacheControl(marker).build());
      }
      if (block.isImage()) {
        return ContentBlockParam.ofImage(block.asImage().toBuilder().cacheControl(marker).build());
      }
      if (block.isDocument()) {
        return ContentBlockParam.ofDocument(
            block.asDocument().toBuilder().cacheControl(marker).build());
      }
      if (block.isToolResult()) {
        return ContentBlockParam.ofToolResult(
            block.asToolResult().toBuilder().cacheControl(marker).build());
      }
      return block;
    }

    MessageParam param() {
      if (blocks.isEmpty()) {
        say("(nothing)");
      }
      return role.equals(MessageParam.Role.USER)
          ? MessageParam.ofUserOfContentBlockParams(blocks)
          : MessageParam.ofAssistantOfContentBlockParams(blocks);
    }
  }

  static boolean mayDropThoughts(MessageCreateParams params) {
    return params
        .thinking()
        .filter(it ->
            it.adaptive().filter(MessagesRequests::binds).isPresent()
                || it.enabled().filter(MessagesRequests::binds).isPresent())
        .isPresent();
  }

  private static boolean binds(ThinkingConfigAdaptive thinking) {
    return thinking._additionalProperties().containsKey(BINDING);
  }

  private static boolean binds(ThinkingConfigEnabled thinking) {
    return thinking._additionalProperties().containsKey(BINDING);
  }

  MessageCreateParams params(InferenceContext context, InferenceOptions options) {
    // Told that it may not call the tools it is shown, Claude says nothing at all. So it is not
    // shown them. Then the request begins like no other, so there is no use in remembering it.
    boolean mustAnswer = options.toolChoice() == ToolChoice.ANSWER && !context.tools().isEmpty();
    var marker = mustAnswer ? Optional.<CacheControlEphemeral>empty() : marker();

    // Tools come before this, whatever the order here, so they are remembered too.
    var instructions = TextBlockParam.builder().text(context.instructions());
    marker.ifPresent(instructions::cacheControl);
    var params =
        MessageCreateParams.builder()
            .model(options.model())
            .maxTokens(AnthropicSettings.most(options))
            .systemOfTextBlockParams(List.of(instructions.build()))
            .messages(messages(context, marker));
    if (!mustAnswer) {
      context.tools().forEach(tool -> params.addTool(offered(tool)));
    }
    if (options.toolChoice() == ToolChoice.REQUIRED) {
      params.toolChoice(ToolChoiceAny.builder().build());
    }
    thinking(context).ifPresent(params::thinking);
    if (options.answer().isPresent() || settings.effort().isPresent()) {
      var output = OutputConfig.builder();
      settings.effort().ifPresent(it -> output.effort(OutputConfig.Effort.of(sent(it))));
      options
          .answer()
          .ifPresent(it ->
              output.format(
                  JsonOutputFormat.builder()
                      .schema(
                          JsonOutputFormat.Schema.builder()
                              .additionalProperties(AnthropicSchemas.answer(it))
                              .build())
                      .build()));
      params.outputConfig(output.build());
    }
    settings
        .serviceTier()
        .ifPresent(it -> params.serviceTier(MessageCreateParams.ServiceTier.of(sent(it))));
    return params.build();
  }

  private static String sent(Enum<?> value) {
    return value.name().toLowerCase(Locale.ROOT);
  }

  private static Tool offered(ToolDescriptor tool) {
    return Tool.builder()
        .name(tool.name())
        .description(tool.description())
        .inputSchema(AnthropicSchemas.arguments(tool.arguments()))
        .build();
  }

  private Optional<CacheControlEphemeral> marker() {
    return switch (settings.cacheTtl()) {
      case FIVE_MINUTES -> Optional.of(CacheControlEphemeral.builder().build());
      case ONE_HOUR ->
          Optional.of(
              CacheControlEphemeral.builder().ttl(CacheControlEphemeral.Ttl.TTL_1H).build());
      case DISABLED -> Optional.empty();
    };
  }

  private Optional<ThinkingConfigParam> thinking(InferenceContext context) {
    if (settings.thinking().isEmpty()) {
      // It thought without being asked to. Going on like that has to be asked for, since there is
      // no other way to say what to do with a thought that is no longer good.
      return context.activeTurn().exchanges().stream().anyMatch(MessagesRequests::hasThoughts)
          ? Optional.of(adaptive())
          : Optional.empty();
    }
    return Optional.of(
        switch (settings.thinking().get()) {
          case ENABLED ->
              ThinkingConfigParam.ofEnabled(
                  ThinkingConfigEnabled.builder()
                      .budgetTokens(settings.budget())
                      .putAdditionalProperty(BINDING, DROP)
                      .build());
          case ADAPTIVE -> adaptive();
          case DISABLED -> ThinkingConfigParam.ofDisabled(ThinkingConfigDisabled.builder().build());
          case BETWEEN_TOOLS ->
              ThinkingConfigParam.ofBetweenTools(ThinkingConfigBetweenTools.builder().build());
        });
  }

  private static ThinkingConfigParam adaptive() {
    return ThinkingConfigParam.ofAdaptive(
        ThinkingConfigAdaptive.builder().putAdditionalProperty(BINDING, DROP).build());
  }

  private static boolean hasThoughts(Exchange exchange) {
    return exchange.request().stream()
        .anyMatch(it -> it instanceof VendorData data && thought(data).isPresent());
  }

  private static Optional<ContentBlockParam> thought(VendorData data) {
    return data.vendor().equals(AnthropicProvider.VENDOR)
        ? Thoughts.read(data.payload())
        : Optional.empty();
  }

  /**
   * In the order of the strata, so that as much as possible has been seen before. Of the four
   * markers there may be, one is after the instructions. The others are where the next request will
   * still be the same: at the end of the history for the next turn, and at the end of the last two
   * steps for the next step.
   */
  private List<MessageParam> messages(
      InferenceContext context, Optional<CacheControlEphemeral> marker) {
    List<Draft> drafts = new ArrayList<>();
    if (!context.summaries().isEmpty()) {
      var summaries = Draft.user();
      summaries.say(written("summary", context.summaries()));
      drafts.add(summaries);
    }
    context.history().forEach(turn -> over(drafts, turn));
    if (!drafts.isEmpty()) {
      drafts.getLast().mark(marker);
    }

    var active = context.activeTurn();
    var opening = Draft.user();
    opening.say(known(context));
    active.input().forEach(it -> add(opening, it));
    var notes = ambient(active).iterator();
    opening.say(notes.next());
    List<Draft> steps = new ArrayList<>(List.of(opening));
    drafts.add(opening);
    for (var exchange : active.exchanges()) {
      drafts.add(asking(exchange, settings.remembersThoughts()));
      steps.add(answering(exchange));
      steps.getLast().say(notes.next());
      drafts.add(steps.getLast());
    }
    steps.subList(Math.max(0, steps.size() - 2), steps.size()).forEach(it -> it.mark(marker));
    return drafts.stream().map(Draft::param).toList();
  }

  private static void over(List<Draft> drafts, Turn turn) {
    var result = turn.result().orElseThrow();
    if (result instanceof Result.Refused) {
      return;
    }
    var opening = Draft.user();
    turn.input().forEach(it -> add(opening, it));
    drafts.add(opening);
    for (var exchange : turn.exchanges()) {
      // Thoughts are left out once a turn is over: what was known then is no longer before them.
      drafts.add(asking(exchange, false));
      drafts.add(answering(exchange));
    }
    var ending = Draft.assistant();
    if (result instanceof Result.Answered(var content)) {
      content.stream().filter(it -> !(it instanceof VendorData)).forEach(it -> add(ending, it));
    } else {
      ending.say("(The previous attempt to answer did not complete.)");
    }
    drafts.add(ending);
  }

  private static Draft asking(Exchange exchange, boolean withThoughts) {
    var asking = Draft.assistant();
    exchange.request().stream()
        .filter(it -> withThoughts || !(it instanceof VendorData))
        .forEach(it -> add(asking, it));
    return asking;
  }

  private static Draft answering(Exchange exchange) {
    var answering = Draft.user();
    exchange.results().forEach(it -> answering.blocks().add(answered(it)));
    return answering;
  }

  private static void add(Draft draft, Block block) {
    switch (block) {
      case Text(String text) -> draft.say(text);
      case Commentary(String text) -> draft.say(text);
      case Media media -> draft.blocks().add(AnthropicMedia.shown(media));
      case ToolCall call ->
          draft
              .blocks()
              .add(
                  ContentBlockParam.ofToolUse(
                      ToolUseBlockParam.builder()
                          .id(call.id())
                          .name(call.tool())
                          .input(arguments(call))
                          .build()));
      case VendorData data -> thought(data).ifPresent(draft.blocks()::add);
    }
  }

  /** Another vendor's model may have written something that is not even JSON. */
  private static ToolUseBlockParam.Input arguments(ToolCall call) {
    Map<String, Object> values = null;
    try {
      values = ObjectMappers.jsonMapper().readValue(call.arguments(), new TypeReference<>() {});
    } catch (JsonProcessingException _) {
      // Handled below, as is a null.
    }
    if (values == null) {
      values = Map.of("unreadable", call.arguments());
    }
    var input = ToolUseBlockParam.Input.builder();
    values.forEach((name, value) -> input.putAdditionalProperty(name, JsonValue.from(value)));
    return input.build();
  }

  private static ContentBlockParam answered(ToolResult result) {
    return ContentBlockParam.ofToolResult(
        ToolResultBlockParam.builder()
            .toolUseId(result.callId())
            .contentOfBlocks(
                result.content().stream()
                    .filter(it -> !(it instanceof Text(String text) && text.isBlank()))
                    .map(MessagesRequests::output)
                    .toList())
            .isError(result.failed())
            .build());
  }

  private static ToolResultBlockParam.Content.Block output(ToolResultContent content) {
    return switch (content) {
      case Text(String text) -> output(text);
      case Media media -> {
        var shown = AnthropicMedia.shown(media);
        yield shown
            .image()
            .map(ToolResultBlockParam.Content.Block::ofImage)
            .or(() -> shown.document().map(ToolResultBlockParam.Content.Block::ofDocument))
            .orElseGet(() -> output(shown.asText().text()));
      }
    };
  }

  private static ToolResultBlockParam.Content.Block output(String text) {
    return ToolResultBlockParam.Content.Block.ofText(TextBlockParam.builder().text(text).build());
  }
}
