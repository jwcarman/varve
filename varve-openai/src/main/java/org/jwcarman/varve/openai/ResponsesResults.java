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

import com.openai.models.ResponsesModel;
import com.openai.models.responses.Response;
import com.openai.models.responses.Response.IncompleteDetails;
import com.openai.models.responses.ResponseError;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputRefusal;
import com.openai.models.responses.ResponseOutputText;
import com.openai.models.responses.ResponseStatus;
import com.openai.models.responses.ResponseUsage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.observation.InferenceObservation;

/** From what came back to what it means. */
record ResponsesResults(String vendor) {

  /** What metrics and traces are told of it. */
  static void tell(InferenceObservation seen, Response response) {
    response._id().asString().filter(it -> !it.isBlank()).ifPresent(seen::responseId);
    named(response).ifPresent(seen::responseModel);
    response
        ._serviceTier()
        .asKnown()
        .map(Response.ServiceTier::asString)
        .ifPresent(seen::responseServiceTier);
    var error = response.error().flatMap(ResponseError::code).map(ResponseError.Code::asString);
    error.ifPresent(seen::errorType);
    if (response.error().isEmpty()) {
      response
          .incompleteDetails()
          .flatMap(IncompleteDetails::reason)
          .map(IncompleteDetails.Reason::asString)
          .or(() -> response._status().asKnown().map(ResponseStatus::asString))
          .ifPresent(seen::finishReason);
    }
  }

  InferenceResult read(Response response, String asked) {
    var usage = usage(response, asked);
    if (response.error().isPresent()) {
      var error = response.error().get();
      return OpenAiFailures.of(
          error.code().map(ResponseError.Code::asString).orElse("unknown"),
          error.message().orElse(""),
          usage);
    }
    var output = response.output().orElseGet(List::of);
    Optional<String> refusal =
        output.stream()
            .flatMap(item -> item.message().stream())
            .flatMap(message -> message.content().orElseGet(List::of).stream())
            .flatMap(content -> content.refusal().stream())
            .map(ResponseOutputRefusal::refusalOrThrow)
            .findFirst();
    if (refusal.isPresent()) {
      return new Refusal(refusal.get(), usage);
    }
    if (stoppedFor(response, IncompleteDetails.Reason.CONTENT_FILTER)) {
      return new Refusal("content_filter", usage);
    }
    boolean cutOff = stoppedFor(response, IncompleteDetails.Reason.MAX_OUTPUT_TOKENS);
    if (output.stream().anyMatch(ResponseOutputItem::isFunctionCall)) {
      // A call that was cut off can still look like a whole one, and somebody would act on it.
      if (cutOff) {
        return new Failure(Kind.PERMANENT, "it ran out of room while calling a tool", usage);
      }
      if (output.stream()
          .flatMap(item -> item.functionCall().stream())
          .anyMatch(it -> it.nameOrThrow().isBlank())) {
        return new Failure(Kind.TRANSIENT, "it called a tool without saying which", usage);
      }
      return ChatResults.wanting(asking(output), usage);
    }
    var answer = answering(output);
    if (answer.stream().noneMatch(Text.class::isInstance)) {
      return new Failure(
          Kind.PERMANENT,
          cutOff ? "it ran out of room before it answered" : "the answer was empty",
          usage);
    }
    return cutOff ? new Truncated(answer, usage) : new Answer(answer, usage);
  }

  private static boolean stoppedFor(Response response, IncompleteDetails.Reason reason) {
    return response.status().filter(ResponseStatus.INCOMPLETE::equals).isPresent()
        && response
            .incompleteDetails()
            .flatMap(IncompleteDetails::reason)
            .filter(reason::equals)
            .isPresent();
  }

  /** Words that come with calls are not an answer. */
  private List<ToolCallContent> asking(List<ResponseOutputItem> output) {
    List<ToolCallContent> content = new ArrayList<>();
    for (var item : output) {
      item.message()
          .map(ResponsesResults::text)
          .filter(it -> !it.isBlank())
          .ifPresent(it -> content.add(new Commentary(it)));
      item.functionCall()
          .ifPresent(it ->
              content.add(
                  new ToolCall(
                      ChatResults.id(it._callId()), it.nameOrThrow(), it.argumentsOrThrow())));
      kept(item).ifPresent(content::add);
    }
    return content;
  }

  private List<AnswerContent> answering(List<ResponseOutputItem> output) {
    List<AnswerContent> content = new ArrayList<>();
    for (var item : output) {
      item.message()
          .filter(it -> !text(it).isBlank())
          .ifPresent(it ->
              content.add(
                  it.phase().filter(ResponseOutputMessage.Phase.COMMENTARY::equals).isPresent()
                      ? new Commentary(text(it))
                      : new Text(text(it))));
      kept(item).ifPresent(content::add);
    }
    return content;
  }

  private static String text(ResponseOutputMessage message) {
    return message.content().orElseGet(List::of).stream()
        .flatMap(content -> content.outputText().stream())
        .map(ResponseOutputText::textOrThrow)
        .collect(Collectors.joining());
  }

  private Optional<VendorData> kept(ResponseOutputItem item) {
    return item.reasoning()
        .flatMap(ResponsesReasoning::written)
        .map(it -> new VendorData(vendor, it));
  }

  /** A count that is missing or makes no sense is left out, since the answer is still good. */
  private static Usage usage(Response response, String asked) {
    String model = named(response).orElse(asked);
    Optional<ResponseUsage> given = response._usage().asKnown();
    if (given.isEmpty()) {
      return Usage.unreported(model);
    }
    var it = given.get();
    var in = it._inputTokensDetails().asKnown();
    var out = it._outputTokensDetails().asKnown();
    return new Usage(
        model,
        ChatResults.count(it._inputTokens().asKnown()),
        ChatResults.count(it._outputTokens().asKnown()),
        ChatResults.count(in.flatMap(details -> details._cachedTokens().asKnown())),
        ChatResults.count(in.flatMap(details -> details._cacheWriteTokens().asKnown())),
        ChatResults.count(out.flatMap(details -> details._reasoningTokens().asKnown())));
  }

  private static Optional<String> named(Response response) {
    return response._model().asKnown().map(ResponsesResults::name).filter(it -> !it.isBlank());
  }

  private static String name(ResponsesModel model) {
    if (model.isString()) {
      return model.asString();
    }
    return model.isChat() ? model.asChat().asString() : model.asOnly().asString();
  }
}
