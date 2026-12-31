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
import static org.jwcarman.varve.spi.Rendering.ambient;
import static org.jwcarman.varve.spi.Rendering.joined;
import static org.jwcarman.varve.spi.Rendering.known;
import static org.jwcarman.varve.spi.Rendering.omitted;
import static org.jwcarman.varve.spi.Rendering.said;
import static org.jwcarman.varve.spi.Rendering.written;

import com.openai.models.Reasoning;
import com.openai.models.ReasoningEffort;
import com.openai.models.responses.EasyInputMessage;
import com.openai.models.responses.FunctionTool;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.ResponseFormatTextJsonSchemaConfig;
import com.openai.models.responses.ResponseFunctionCallOutputItem;
import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseIncludable;
import com.openai.models.responses.ResponseInputContent;
import com.openai.models.responses.ResponseInputFile;
import com.openai.models.responses.ResponseInputFileContent;
import com.openai.models.responses.ResponseInputImage;
import com.openai.models.responses.ResponseInputImageContent;
import com.openai.models.responses.ResponseInputItem;
import com.openai.models.responses.ResponseInputText;
import com.openai.models.responses.ResponseInputTextContent;
import com.openai.models.responses.ResponseTextConfig;
import com.openai.models.responses.ToolChoiceOptions;
import java.util.ArrayList;
import java.util.List;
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

/** From what is asked to how the Responses API wants to be asked it. */
record ResponsesRequests(String vendor, OpenAiSettings settings) {

  ResponseCreateParams params(InferenceContext context, InferenceOptions options) {
    var params =
        ResponseCreateParams.builder()
            .model(options.model())
            .inputOfResponse(items(context))
            // Said aloud, since otherwise OpenAI keeps it.
            .store(false)
            // Without this the reasoning would be lost, as nothing is kept.
            .addInclude(ResponseIncludable.REASONING_ENCRYPTED_CONTENT);
    context.tools().forEach(tool -> params.addTool(offered(tool)));
    // AUTO is what saying nothing means.
    if (options.toolChoice() == ToolChoice.REQUIRED) {
      params.toolChoice(ToolChoiceOptions.REQUIRED);
    } else if (options.toolChoice() == ToolChoice.ANSWER && !context.tools().isEmpty()) {
      params.toolChoice(ToolChoiceOptions.NONE);
    }
    options.answerSchema().ifPresent(shape -> params.text(enforced(shape)));
    options.maxOutputTokens().ifPresent(params::maxOutputTokens);
    // Only if asked for: a model that cannot reason turns away anything said about it.
    if (settings.effort().isPresent() || settings.summary().isPresent()) {
      var reasoning = Reasoning.builder();
      settings
          .effort()
          .ifPresent(it -> reasoning.effort(ReasoningEffort.of(OpenAiSettings.sent(it))));
      settings
          .summary()
          .ifPresent(it -> reasoning.summary(Reasoning.Summary.of(OpenAiSettings.sent(it))));
      params.reasoning(reasoning.build());
    }
    settings
        .serviceTier()
        .ifPresent(
            it -> params.serviceTier(ResponseCreateParams.ServiceTier.of(OpenAiSettings.sent(it))));
    return params.build();
  }

  private static FunctionTool offered(ToolDescriptor tool) {
    var projected = OpenAiSchemas.strict(tool.arguments());
    var function =
        FunctionTool.builder()
            .name(tool.name())
            .description(tool.description())
            .parameters(
                FunctionTool.Parameters.builder().additionalProperties(projected.schema()).build())
            .strict(projected.strict());
    // Strict mode is about what the model writes, and it does not write this.
    tool.output()
        .map(OpenAiSchemas::values)
        .ifPresent(shape ->
            function.outputSchema(
                FunctionTool.OutputSchema.builder().additionalProperties(shape).build()));
    return function.build();
  }

  private static ResponseTextConfig enforced(Schema shape) {
    var projected = OpenAiSchemas.strict(shape);
    return ResponseTextConfig.builder()
        .format(
            ResponseFormatTextJsonSchemaConfig.builder()
                .name("answer")
                .schema(
                    ResponseFormatTextJsonSchemaConfig.Schema.builder()
                        .additionalProperties(projected.schema())
                        .build())
                .strict(projected.strict())
                .build())
        .build();
  }

  /**
   * In the order of the strata, so that as much as possible has been seen before. The instructions
   * are a message, since what is in the field OpenAI has for them comes after all of this for its
   * newer models, and is never remembered.
   */
  private List<ResponseInputItem> items(InferenceContext context) {
    List<ResponseInputItem> items = new ArrayList<>();
    items.add(message(EasyInputMessage.Role.DEVELOPER, context.instructions()));
    if (!context.summaries().isEmpty()) {
      items.add(message(EasyInputMessage.Role.USER, written("summary", context.summaries())));
    }
    context.history().forEach(turn -> over(items, turn));

    var active = context.activeTurn();
    var notes = ambient(active).iterator();
    items.add(user(known(context), active.input(), notes.next()));
    for (var exchange : active.exchanges()) {
      exchange(items, exchange, true);
      String note = notes.next();
      if (!note.isEmpty()) {
        items.add(message(EasyInputMessage.Role.USER, note));
      }
    }
    return items;
  }

  private void over(List<ResponseInputItem> items, Turn turn) {
    var result = turn.result().orElseThrow();
    items.add(user("", turn.input(), ""));
    turn.exchanges().forEach(exchange -> exchange(items, exchange, false));
    items.add(
        result instanceof Result.Answered(var content)
            ? message(EasyInputMessage.Role.ASSISTANT, said(content))
            : message(EasyInputMessage.Role.SYSTEM, FAILED_TURN));
  }

  /**
   * @param active whether the model still needs its own reasoning. OpenAI ignores it once a turn is
   *     over, so then it would only cost money.
   */
  private void exchange(List<ResponseInputItem> items, Exchange exchange, boolean active) {
    for (var block : exchange.request()) {
      switch (block) {
        case Commentary(String text) -> items.add(message(EasyInputMessage.Role.ASSISTANT, text));
        case ToolCall call -> items.add(called(call));
        case VendorData data when active && data.vendor().equals(vendor) ->
            ResponsesReasoning.read(data.payload())
                .map(ResponseInputItem::ofReasoning)
                .ifPresent(items::add);
        case VendorData _ -> {
          // Another vendor's, or no longer needed.
        }
      }
    }
    exchange.results().forEach(result -> items.add(answered(result)));
  }

  private static ResponseInputItem called(ToolCall call) {
    return ResponseInputItem.ofFunctionCall(
        ResponseFunctionToolCall.builder()
            .callId(call.id())
            .name(call.tool())
            .arguments(call.arguments())
            .build());
  }

  private static ResponseInputItem answered(ToolResult result) {
    var output = ResponseInputItem.FunctionCallOutput.builder().callId(result.callId());
    if (result.content().stream().noneMatch(ResponsesRequests::canBeShown)) {
      output.output(said(result));
    } else {
      List<ResponseFunctionCallOutputItem> parts = new ArrayList<>();
      if (result.failed()) {
        parts.add(output("Error:"));
      }
      result.content().forEach(it -> parts.add(output(it)));
      output.outputOfResponseFunctionCallOutputItemList(parts);
    }
    return ResponseInputItem.ofFunctionCallOutput(output.build());
  }

  private static boolean canBeShown(Object content) {
    return content instanceof Media media
        && (OpenAiMedia.isImage(media) || OpenAiMedia.isDocument(media));
  }

  private static ResponseFunctionCallOutputItem output(ToolResultContent content) {
    return switch (content) {
      case Text(String text) -> output(text);
      case Media media when OpenAiMedia.isImage(media) ->
          ResponseFunctionCallOutputItem.ofInputImage(
              ResponseInputImageContent.builder().imageUrl(OpenAiMedia.url(media)).build());
      case Media media when OpenAiMedia.isDocument(media) ->
          ResponseFunctionCallOutputItem.ofInputFile(
              ResponseInputFileContent.builder()
                  .fileData(OpenAiMedia.url(media))
                  .filename(OpenAiMedia.fileName(media))
                  .build());
      case Media media -> output(omitted(media));
    };
  }

  private static ResponseFunctionCallOutputItem output(String text) {
    return ResponseFunctionCallOutputItem.ofInputText(
        ResponseInputTextContent.builder().text(text).build());
  }

  private static ResponseInputItem user(String before, List<InputContent> input, String after) {
    if (input.stream().noneMatch(ResponsesRequests::canBeShown)) {
      return message(EasyInputMessage.Role.USER, joined(before, said(input), after));
    }
    List<ResponseInputContent> parts = new ArrayList<>();
    if (!before.isEmpty()) {
      parts.add(text(before));
    }
    input.forEach(it -> parts.add(part(it)));
    if (!after.isEmpty()) {
      parts.add(text(after));
    }
    return ResponseInputItem.ofEasyInputMessage(
        EasyInputMessage.builder()
            .role(EasyInputMessage.Role.USER)
            .contentOfResponseInputMessageContentList(parts)
            .build());
  }

  private static ResponseInputContent part(InputContent content) {
    return switch (content) {
      case Text(String text) -> text(text);
      case Media media when OpenAiMedia.isImage(media) ->
          ResponseInputContent.ofInputImage(
              ResponseInputImage.builder()
                  .detail(ResponseInputImage.Detail.AUTO)
                  .imageUrl(OpenAiMedia.url(media))
                  .build());
      case Media media when OpenAiMedia.isDocument(media) ->
          ResponseInputContent.ofInputFile(
              ResponseInputFile.builder()
                  .fileData(OpenAiMedia.url(media))
                  .filename(OpenAiMedia.fileName(media))
                  .build());
      case Media media -> text(omitted(media));
    };
  }

  private static ResponseInputContent text(String text) {
    return ResponseInputContent.ofInputText(ResponseInputText.builder().text(text).build());
  }

  private static ResponseInputItem message(EasyInputMessage.Role role, String text) {
    return ResponseInputItem.ofEasyInputMessage(
        EasyInputMessage.builder().role(role).content(text).build());
  }
}
