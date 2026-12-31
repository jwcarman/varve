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

import static org.jwcarman.varve.spi.Rendering.FAILED_TURN;
import static org.jwcarman.varve.spi.Rendering.SHAPE_REMINDER;
import static org.jwcarman.varve.spi.Rendering.ambient;
import static org.jwcarman.varve.spi.Rendering.joined;
import static org.jwcarman.varve.spi.Rendering.known;
import static org.jwcarman.varve.spi.Rendering.omitted;
import static org.jwcarman.varve.spi.Rendering.said;
import static org.jwcarman.varve.spi.Rendering.written;

import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.ReasoningEffort;
import com.openai.models.ResponseFormatJsonSchema;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionContentPart;
import com.openai.models.chat.completions.ChatCompletionContentPartImage;
import com.openai.models.chat.completions.ChatCompletionContentPartText;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionToolChoiceOption;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import com.openai.models.chat.completions.ChatCompletionUserMessageParam;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jwcarman.varve.Block.InputContent;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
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

/** From what is asked to how OpenAI wants to be asked it. */
final class ChatRequests {

  private static final String NOTHING = "(nothing)";

  private ChatRequests() {}

  static ChatCompletionCreateParams.Builder params(
      InferenceContext context,
      InferenceOptions options,
      boolean statesShape,
      OpenAiSettings settings) {
    var params = ChatCompletionCreateParams.builder().model(options.model());
    params.addSystemMessage(
        joined(
            context.instructions(),
            options.answerSchema().filter(_ -> statesShape).map(Rendering::shape).orElse("")));
    messages(params, context, statesShape ? SHAPE_REMINDER : "");
    context.tools().forEach(tool -> params.addFunctionTool(offered(tool, settings.strictTools())));
    // AUTO is what saying nothing means, and some servers would rather hear nothing.
    if (options.toolChoice() == ToolChoice.REQUIRED) {
      // Sent even if there are no tools, so that OpenAI turns it away instead of nobody noticing.
      params.toolChoice(ChatCompletionToolChoiceOption.Auto.REQUIRED);
    } else if (options.toolChoice() == ToolChoice.ANSWER && !context.tools().isEmpty()) {
      params.toolChoice(ChatCompletionToolChoiceOption.Auto.NONE);
    }
    options.answerSchema().filter(_ -> !statesShape).ifPresent(shape -> enforce(params, shape));
    options.maxOutputTokens().ifPresent(params::maxCompletionTokens);
    settings
        .effort()
        .ifPresent(it -> params.reasoningEffort(ReasoningEffort.of(OpenAiSettings.sent(it))));
    settings
        .serviceTier()
        .ifPresent(it ->
            params.serviceTier(ChatCompletionCreateParams.ServiceTier.of(OpenAiSettings.sent(it))));
    return params;
  }

  private static FunctionDefinition offered(ToolDescriptor tool, boolean strict) {
    var function = FunctionDefinition.builder().name(tool.name()).description(tool.description());
    if (strict) {
      var projected = OpenAiSchemas.strict(tool.arguments());
      return function.parameters(parameters(projected.schema())).strict(projected.strict()).build();
    }
    return function.parameters(parameters(OpenAiSchemas.values(tool.arguments()))).build();
  }

  private static FunctionParameters parameters(Map<String, JsonValue> schema) {
    return FunctionParameters.builder().additionalProperties(schema).build();
  }

  /** In the order of the strata, so that as much as possible has been seen before. */
  private static void messages(
      ChatCompletionCreateParams.Builder params, InferenceContext context, String reminder) {
    if (!context.summaries().isEmpty()) {
      params.addUserMessage(written("summary", context.summaries()));
    }
    context.history().forEach(turn -> over(params, turn));

    var active = context.activeTurn();
    List<String> said = new ArrayList<>(ambient(active));
    said.addLast(joined(said.removeLast(), reminder));
    var notes = said.iterator();
    params.addMessage(user(known(context), active.input(), notes.next()));
    for (var exchange : active.exchanges()) {
      exchange(params, exchange);
      String note = notes.next();
      if (!note.isEmpty()) {
        params.addUserMessage(note);
      }
    }
  }

  private static void over(ChatCompletionCreateParams.Builder params, Turn turn) {
    params.addMessage(user("", turn.input(), ""));
    turn.exchanges().forEach(exchange -> exchange(params, exchange));
    if (turn.result().orElseThrow() instanceof Result.Answered(var content)) {
      params.addAssistantMessage(said(content));
    } else {
      params.addSystemMessage(FAILED_TURN);
    }
  }

  /** One string if it can be, since not every server understands parts. */
  private static ChatCompletionUserMessageParam user(
      String before, List<InputContent> input, String after) {
    var message = ChatCompletionUserMessageParam.builder();
    if (input.stream().allMatch(Text.class::isInstance)) {
      String text = input.stream().map(it -> ((Text) it).text()).collect(Collectors.joining());
      return message.content(joined(before, text, after)).build();
    }
    List<ChatCompletionContentPart> parts = new ArrayList<>();
    if (!before.isEmpty()) {
      parts.add(text(before));
    }
    input.forEach(it -> parts.add(part(it)));
    if (!after.isEmpty()) {
      parts.add(text(after));
    }
    return message.contentOfArrayOfContentParts(parts).build();
  }

  private static ChatCompletionContentPart part(InputContent content) {
    return switch (content) {
      case Text(String text) -> text(text);
      case Media media when OpenAiMedia.isImage(media) ->
          ChatCompletionContentPart.ofImageUrl(
              ChatCompletionContentPartImage.builder()
                  .imageUrl(
                      ChatCompletionContentPartImage.ImageUrl.builder()
                          .url(OpenAiMedia.url(media))
                          .build())
                  .build());
      case Media media when OpenAiMedia.isDocument(media) ->
          ChatCompletionContentPart.ofFile(
              ChatCompletionContentPart.File.builder()
                  .file(
                      ChatCompletionContentPart.File.FileObject.builder()
                          .fileData(OpenAiMedia.url(media))
                          .filename(OpenAiMedia.fileName(media))
                          .build())
                  .build());
      case Media media -> text(omitted(media));
    };
  }

  private static ChatCompletionContentPart text(String text) {
    return ChatCompletionContentPart.ofText(
        ChatCompletionContentPartText.builder().text(text).build());
  }

  private static void exchange(ChatCompletionCreateParams.Builder params, Exchange exchange) {
    // Vendor data is left out: this API has none of its own.
    var asking = ChatCompletionAssistantMessageParam.builder();
    String said = said(exchange.request());
    if (!said.isBlank()) {
      asking.content(said);
    }
    exchange.calls().forEach(call -> asking.addToolCall(called(call)));
    params.addMessage(asking.build());
    exchange.results().forEach(result -> params.addMessage(answered(result)));
  }

  private static ChatCompletionMessageFunctionToolCall called(ToolCall call) {
    return ChatCompletionMessageFunctionToolCall.builder()
        .id(call.id())
        .function(
            ChatCompletionMessageFunctionToolCall.Function.builder()
                .name(call.tool())
                .arguments(call.arguments())
                .build())
        .build();
  }

  /**
   * Only words can go here, and there is nowhere else to say that it failed. Not every server takes
   * a blank one.
   */
  private static ChatCompletionToolMessageParam answered(ToolResult result) {
    String said = said(result);
    return ChatCompletionToolMessageParam.builder()
        .toolCallId(result.callId())
        .content(said.isBlank() ? NOTHING : said)
        .build();
  }

  private static void enforce(ChatCompletionCreateParams.Builder params, Schema shape) {
    var projected = OpenAiSchemas.strict(shape);
    params.responseFormat(
        ResponseFormatJsonSchema.builder()
            .jsonSchema(
                ResponseFormatJsonSchema.JsonSchema.builder()
                    .name("answer")
                    .schema(
                        ResponseFormatJsonSchema.JsonSchema.Schema.builder()
                            .additionalProperties(projected.schema())
                            .build())
                    .strict(projected.strict())
                    .build())
            .build());
  }
}
