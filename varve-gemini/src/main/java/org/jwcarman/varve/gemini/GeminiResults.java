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

import com.google.genai.gaos.models.interactions.FunctionCallStep;
import com.google.genai.gaos.models.interactions.InteractionStatus;
import com.google.genai.gaos.models.interactions.ModelOutputStep;
import com.google.genai.gaos.models.interactions.Step;
import com.google.genai.gaos.models.interactions.ThoughtStep;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.spi.Rendering;

/** From what came back to what it means. */
final class GeminiResults {

  private GeminiResults() {}

  /**
   * @param unfence whether its answer is JSON that may be in a code block
   */
  static InferenceResult read(Reply reply, boolean unfence) {
    var usage = reply.usage();
    if (reply.error().isPresent()) {
      return GeminiFailures.of(reply.error().get(), usage);
    }
    if (reply.status().isEmpty()) {
      return new Failure(Kind.UNKNOWN, "the connection ended before the answer did", usage);
    }
    String status = reply.status().get().value();
    // The second is for whoever wants to go on from there. Nothing here does.
    boolean cutOff =
        status.equals(InteractionStatus.INCOMPLETE.value())
            || status.equals(InteractionStatus.REQUIRES_CONTINUATION.value());
    if (!cutOff
        && !status.equals(InteractionStatus.COMPLETED.value())
        && !status.equals(InteractionStatus.REQUIRES_ACTION.value())) {
      return new Failure(Kind.UNKNOWN, "it ended as " + status, usage);
    }
    var steps = reply.steps();
    var calls =
        steps.stream()
            .filter(FunctionCallStep.class::isInstance)
            .map(FunctionCallStep.class::cast)
            .toList();
    if (!calls.isEmpty()) {
      // A call that was cut off can still look like a whole one, and somebody would act on it.
      if (cutOff) {
        return new Failure(Kind.PERMANENT, "it ran out of room while calling a tool", usage);
      }
      if (calls.stream().anyMatch(it -> it.name().filter(name -> !name.isBlank()).isEmpty())) {
        return new Failure(Kind.TRANSIENT, "it called a tool without saying which", usage);
      }
      return wanting(asking(reply), usage);
    }
    var answer = answering(steps, unfence);
    if (answer.stream().noneMatch(Text.class::isInstance)) {
      return new Failure(
          Kind.PERMANENT,
          cutOff ? "it ran out of room before it answered" : "the answer was empty",
          usage);
    }
    return cutOff ? new Truncated(answer, usage) : new Answer(answer, usage);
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
  private static List<ToolCallContent> asking(Reply reply) {
    List<ToolCallContent> content = new ArrayList<>();
    for (var step : reply.steps()) {
      switch (step) {
        case ThoughtStep it -> content.add(Thoughts.kept(it));
        case ModelOutputStep it -> said(it).map(Commentary::new).forEach(content::add);
        case FunctionCallStep it ->
            content.add(
                new ToolCall(
                    it.id()
                        .filter(id -> !id.isBlank())
                        .orElseGet(() -> "call-" + UUID.randomUUID()),
                    it.name().orElseThrow(),
                    reply.argumentsOf(it)));
        default -> {
          // From a tool of Google's own, and nobody offered it one.
        }
      }
    }
    return content;
  }

  private static List<AnswerContent> answering(List<Step> steps, boolean unfence) {
    List<AnswerContent> content = new ArrayList<>();
    for (var step : steps) {
      switch (step) {
        case ThoughtStep it -> content.add(Thoughts.kept(it));
        case ModelOutputStep it ->
            said(it)
                .map(words -> unfence ? Rendering.unfenced(words) : words)
                .map(Text::new)
                .forEach(content::add);
        default -> {
          // As above.
        }
      }
    }
    return content;
  }

  private static Stream<String> said(ModelOutputStep step) {
    return Reply.words(step.content()).stream().filter(it -> !it.isBlank());
  }
}
