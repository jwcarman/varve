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

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.Model;
import com.anthropic.models.messages.RefusalStopDetails;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage.ServiceTier;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.observation.InferenceObservation;

/** From what came back to what it means. */
final class MessagesResults {

  private static final Set<StopReason> OUT_OF_ROOM =
      Set.of(StopReason.MAX_TOKENS, StopReason.MODEL_CONTEXT_WINDOW_EXCEEDED);

  private MessagesResults() {}

  /** What metrics and traces are told of it, as far as it goes. */
  static void tell(InferenceObservation seen, Message message) {
    message._id().asString().filter(it -> !it.isBlank()).ifPresent(seen::responseId);
    message
        ._model()
        .asKnown()
        .map(Model::asString)
        .filter(it -> !it.isBlank())
        .ifPresent(seen::responseModel);
    message
        ._usage()
        .asKnown()
        .flatMap(it -> it._serviceTier().asKnown())
        .map(ServiceTier::asString)
        .ifPresent(seen::responseServiceTier);
    message._stopReason().asKnown().map(StopReason::asString).ifPresent(seen::finishReason);
  }

  static InferenceResult read(Message message) {
    var usage = Count.of(message);
    var stopped = message.stopReason();
    if (stopped.filter(StopReason.REFUSAL::equals).isPresent()) {
      return new Refusal(reason(message.stopDetails()), usage);
    }
    if (stopped.filter(StopReason.SCHEMA_ENFORCEMENT_FAILED::equals).isPresent()) {
      return new Failure(Kind.TRANSIENT, "what it wrote did not fit the schema", usage);
    }
    boolean cutOff = stopped.filter(OUT_OF_ROOM::contains).isPresent();
    if (message.content().stream().anyMatch(ContentBlock::isToolUse)) {
      // A call that was cut off can still look like a whole one, and somebody would act on it.
      if (cutOff) {
        return new Failure(Kind.PERMANENT, "it ran out of room while calling a tool", usage);
      }
      if (message.content().stream()
          .flatMap(block -> block.toolUse().stream())
          .anyMatch(it -> it.id().isBlank() || it.name().isBlank())) {
        return new Failure(Kind.TRANSIENT, "it called a tool without saying which", usage);
      }
      return wanting(asking(message), usage);
    }
    var answer = answering(message);
    if (answer.stream().noneMatch(Text.class::isInstance)) {
      return new Failure(
          Kind.PERMANENT,
          cutOff ? "it ran out of room before it answered" : "the answer was empty",
          usage);
    }
    return cutOff ? new Truncated(answer, usage) : new Answer(answer, usage);
  }

  private static String reason(Optional<RefusalStopDetails> details) {
    return details
        .flatMap(RefusalStopDetails::explanation)
        .or(() ->
            details
                .flatMap(RefusalStopDetails::category)
                .map(RefusalStopDetails.Category::asString))
        .orElse("it gave no reason");
  }

  /** Nobody could say which of two calls with one id a result is for. */
  private static InferenceResult wanting(List<ToolCallContent> content, Usage usage) {
    var wanted = new ToolCalls(content, usage);
    long ids = wanted.calls().stream().map(ToolCall::id).distinct().count();
    return ids < wanted.calls().size()
        ? new Failure(Kind.TRANSIENT, "it gave two calls the same id", usage)
        : wanted;
  }

  /** Words that come with calls are not an answer. */
  private static List<ToolCallContent> asking(Message message) {
    List<ToolCallContent> content = new ArrayList<>();
    for (var block : message.content()) {
      words(block).ifPresent(it -> content.add(new Commentary(it)));
      block.toolUse().ifPresent(it -> content.add(new ToolCall(it.id(), it.name(), arguments(it))));
      thought(block).ifPresent(content::add);
    }
    return content;
  }

  private static List<AnswerContent> answering(Message message) {
    List<AnswerContent> content = new ArrayList<>();
    for (var block : message.content()) {
      words(block).ifPresent(it -> content.add(new Text(it)));
      thought(block).ifPresent(content::add);
    }
    return content;
  }

  /** Anthropic will not have blank ones back. */
  private static Optional<String> words(ContentBlock block) {
    return block.text().map(TextBlock::text).filter(it -> !it.isBlank());
  }

  private static Optional<VendorData> thought(ContentBlock block) {
    return Thoughts.written(block).map(it -> new VendorData(AnthropicProvider.VENDOR, it));
  }

  private static String arguments(ToolUseBlock call) {
    try {
      return ObjectMappers.jsonMapper().writeValueAsString(call._input());
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
