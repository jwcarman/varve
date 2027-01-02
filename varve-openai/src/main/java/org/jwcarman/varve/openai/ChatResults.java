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

import com.openai.core.JsonField;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletion.Choice.FinishReason;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.completions.CompletionUsage;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Stream;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.Rendering;

/** From what came back to what it means. */
final class ChatResults {

  private ChatResults() {}

  /** What metrics and traces are told of it. */
  static void tell(InferenceObservation seen, ChatCompletion completion) {
    completion._id().asString().filter(it -> !it.isBlank()).ifPresent(seen::responseId);
    completion._model().asString().filter(it -> !it.isBlank()).ifPresent(seen::responseModel);
    completion
        ._serviceTier()
        .asKnown()
        .map(ChatCompletion.ServiceTier::asString)
        .ifPresent(seen::responseServiceTier);
    completion._choices().asKnown().stream()
        .flatMap(List::stream)
        .limit(1)
        .flatMap(it -> it._finishReason().asKnown().stream())
        .map(FinishReason::asString)
        .forEach(seen::finishReason);
  }

  /**
   * @param unfence whether an answer is JSON that may be in a code block
   */
  static InferenceResult read(ChatCompletion completion, String asked, boolean unfence) {
    String model = completion._model().asString().filter(it -> !it.isBlank()).orElse(asked);
    var usage = usage(completion._usage().asKnown(), model);
    if (completion.choicesOrThrow().isEmpty()) {
      return new Failure(Kind.PERMANENT, "there was nothing in the answer", usage);
    }
    var choice = completion.choicesOrThrow().getFirst();
    var message = choice.messageOrThrow();
    if (message.refusal().isPresent()) {
      return new Refusal(message.refusal().get(), usage);
    }
    // Whatever came before it was stopped is only a part, and may be what it was stopped for.
    if (choice.finishReason().filter(FinishReason.CONTENT_FILTER::equals).isPresent()) {
      return new Refusal("content_filter", usage);
    }
    // The only other reason to stop that is believed. Servers are careless with the rest.
    boolean cutOff = choice.finishReason().filter(FinishReason.LENGTH::equals).isPresent();
    String text = Said.of(message._content()).text();
    var functions =
        message.toolCalls().orElseGet(List::of).stream()
            .flatMap(it -> it.function().stream())
            .toList();
    if (!functions.isEmpty()) {
      // A call that was cut off can still look like a whole one, and somebody would act on it.
      if (cutOff) {
        return new Failure(Kind.PERMANENT, "it ran out of room while calling a tool", usage);
      }
      if (functions.stream().anyMatch(it -> it.functionOrThrow().nameOrThrow().isBlank())) {
        return new Failure(Kind.TRANSIENT, "it called a tool without saying which", usage);
      }
      return wanting(asking(text, functions.stream().map(ChatResults::call).toList()), usage);
    }
    String answer = unfence ? Rendering.unfenced(text) : text;
    if (answer.isBlank()) {
      return new Failure(
          Kind.PERMANENT,
          cutOff ? "it ran out of room before it said anything" : "the answer was empty",
          usage);
    }
    return cutOff
        ? new Truncated(List.of(new Text(answer)), usage)
        : new Answer(List.of(new Text(answer)), usage);
  }

  /** Nobody could say which of two calls with one id a result is for. */
  static InferenceResult wanting(List<ToolCallContent> content, Usage usage) {
    var wanted = new ToolCalls(content, usage);
    long ids = wanted.calls().stream().map(ToolCall::id).distinct().count();
    return ids < wanted.calls().size()
        ? new Failure(Kind.TRANSIENT, "it gave two calls the same id", usage)
        : wanted;
  }

  /** Words that come with calls are not an answer. */
  private static List<ToolCallContent> asking(String text, List<ToolCall> calls) {
    Stream<ToolCallContent> said =
        text.isBlank() ? Stream.empty() : Stream.of(new Commentary(text));
    return Stream.concat(said, calls.stream()).toList();
  }

  private static ToolCall call(ChatCompletionMessageFunctionToolCall call) {
    var function = call.functionOrThrow();
    return new ToolCall(id(call._id()), function.nameOrThrow(), function.argumentsOrThrow());
  }

  /**
   * Some servers leave it out, and take back any. It has to be some id, and not the same one twice,
   * or nobody could say which call a result is for.
   */
  static String id(JsonField<String> given) {
    return given
        .asString()
        .filter(it -> !it.isBlank())
        .orElseGet(() -> "call_" + UUID.randomUUID());
  }

  /** A count that is missing or makes no sense is left out, since the answer is still good. */
  static Usage usage(Optional<CompletionUsage> given, String model) {
    if (given.isEmpty()) {
      return Usage.unreported(model);
    }
    var it = given.get();
    var in = it._promptTokensDetails().asKnown();
    var out = it._completionTokensDetails().asKnown();
    return new Usage(
        model,
        count(it._promptTokens().asKnown()),
        count(it._completionTokens().asKnown()),
        count(in.flatMap(details -> details._cachedTokens().asKnown())),
        count(in.flatMap(details -> details._cacheWriteTokens().asKnown())),
        count(out.flatMap(details -> details._reasoningTokens().asKnown())));
  }

  static OptionalInt count(Optional<Long> tokens) {
    return tokens.stream()
        .filter(it -> it >= 0 && it <= Integer.MAX_VALUE)
        .mapToInt(Long::intValue)
        .findFirst();
  }
}
