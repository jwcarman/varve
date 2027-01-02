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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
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
import org.jwcarman.varve.spi.Rendering;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceTier;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;

/**
 * From what came back to what it means.
 *
 * @param model as it was asked for, since Bedrock never says
 * @param mustAnswer whether it was told not to call a tool
 * @param unfence whether its answer is JSON that may be in a code block
 */
record ConverseResults(String model, boolean mustAnswer, boolean unfence) {

  private static final Set<String> REFUSED =
      Set.of("guardrail_intervened", "content_filtered", "refusal");
  private static final Set<String> OUT_OF_ROOM =
      Set.of("max_tokens", "model_context_window_exceeded");
  private static final Set<String> MALFORMED =
      Set.of("malformed_model_output", "malformed_tool_use");

  /** What metrics and traces are told of it. */
  static void tell(InferenceObservation seen, ConverseResponse response) {
    Optional.ofNullable(response.stopReasonAsString()).ifPresent(seen::finishReason);
    Optional.ofNullable(response.serviceTier())
        .map(ServiceTier::typeAsString)
        .ifPresent(seen::responseServiceTier);
  }

  InferenceResult read(ConverseResponse response) {
    var usage = usage(model, response.usage());
    String stopped = response.stopReasonAsString();
    if (stopped == null) {
      return new Failure(Kind.UNKNOWN, "it did not say why it stopped", usage);
    }
    if (REFUSED.contains(stopped)) {
      return new Refusal(stopped, usage);
    }
    if (MALFORMED.contains(stopped)) {
      return new Failure(Kind.TRANSIENT, "what it wrote made no sense: " + stopped, usage);
    }
    boolean cutOff = OUT_OF_ROOM.contains(stopped);
    var content = content(response);
    var calls =
        content.stream().filter(it -> it.toolUse() != null).map(ContentBlock::toolUse).toList();
    if (!calls.isEmpty()) {
      return unusable(calls, cutOff)
          .<InferenceResult>map(it -> new Failure(it.kind(), it.why(), usage))
          .orElseGet(() -> wanting(asking(content), usage));
    }
    var answer = answering(content);
    if (answer.stream().noneMatch(Text.class::isInstance)) {
      return new Failure(
          Kind.PERMANENT,
          cutOff ? "it ran out of room before it answered" : "the answer was empty",
          usage);
    }
    return cutOff ? new Truncated(answer, usage) : new Answer(answer, usage);
  }

  private record Problem(Kind kind, String why) {}

  private Optional<Problem> unusable(List<ToolUseBlock> calls, boolean cutOff) {
    // A call that was cut off can still look like a whole one, and somebody would act on it.
    if (cutOff) {
      return Optional.of(new Problem(Kind.PERMANENT, "it ran out of room while calling a tool"));
    }
    if (mustAnswer) {
      return Optional.of(
          new Problem(Kind.TRANSIENT, "it called a tool, though it was told to answer"));
    }
    if (calls.stream().anyMatch(it -> blank(it.toolUseId()) || blank(it.name()))) {
      return Optional.of(new Problem(Kind.TRANSIENT, "it called a tool without saying which"));
    }
    return calls.stream().allMatch(it -> none(it.input()) || it.input().isMap())
        ? Optional.empty()
        : Optional.of(
            new Problem(Kind.TRANSIENT, "it called a tool with arguments nobody can read"));
  }

  private static boolean blank(String text) {
    return text == null || text.isBlank();
  }

  private static boolean none(Document input) {
    return input == null || input.isNull();
  }

  private static List<ContentBlock> content(ConverseResponse response) {
    return response.output() == null || response.output().message() == null
        ? List.of()
        : response.output().message().content();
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
  private List<ToolCallContent> asking(List<ContentBlock> blocks) {
    List<ToolCallContent> content = new ArrayList<>();
    for (var block : blocks) {
      words(block).ifPresent(it -> content.add(new Commentary(it)));
      if (block.toolUse() != null) {
        var call = block.toolUse();
        content.add(
            new ToolCall(
                call.toolUseId(),
                call.name(),
                none(call.input()) ? "{}" : Json.text(Json.value(call.input()))));
      }
      thought(block).ifPresent(content::add);
    }
    return content;
  }

  private List<AnswerContent> answering(List<ContentBlock> blocks) {
    List<AnswerContent> content = new ArrayList<>();
    for (var block : blocks) {
      words(block)
          .map(it -> unfence ? Rendering.unfenced(it) : it)
          .filter(it -> !it.isBlank())
          .ifPresent(it -> content.add(new Text(it)));
      thought(block).ifPresent(content::add);
    }
    return content;
  }

  /** Bedrock will not have blank ones back. */
  private static Optional<String> words(ContentBlock block) {
    return Optional.ofNullable(block.text()).filter(it -> !it.isBlank());
  }

  private Optional<VendorData> thought(ContentBlock block) {
    return Optional.ofNullable(block.reasoningContent()).map(it -> Thoughts.written(model, it));
  }

  /**
   * Bedrock counts what came from a cache, and what went into one, apart from the rest of the
   * input. {@link Usage} does not, so they are added up here. It never says how much was reasoning.
   */
  static Usage usage(String model, TokenUsage tokens) {
    if (tokens == null) {
      return Usage.unreported(model);
    }
    var fresh = known(tokens.inputTokens());
    var output = known(tokens.outputTokens());
    var read = known(tokens.cacheReadInputTokens());
    var written = known(tokens.cacheWriteInputTokens());
    if (fresh.isEmpty()) {
      return new Usage(model, fresh, output, read, written, OptionalInt.empty());
    }
    // If the input is known and a cache is not mentioned, none was used.
    int all = fresh.getAsInt() + read.orElse(0) + written.orElse(0);
    return new Usage(
        model,
        OptionalInt.of(all),
        output,
        OptionalInt.of(read.orElse(0)),
        OptionalInt.of(written.orElse(0)),
        OptionalInt.empty());
  }

  /** One that makes no sense is left out, since the answer is still good. */
  private static OptionalInt known(Integer count) {
    return count == null || count < 0 ? OptionalInt.empty() : OptionalInt.of(count);
  }
}
