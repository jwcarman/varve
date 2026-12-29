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
package org.jwcarman.varve;

import java.util.List;
import java.util.Objects;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;

/** What came of asking. Nothing a vendor does is thrown. */
public sealed interface InferenceResult {

  Usage usage();

  /**
   * The answer. If a shape was asked for its text is JSON, but only the caller can say if it is
   * right.
   */
  record Answer(List<AnswerContent> content, Usage usage) implements InferenceResult {

    public Answer {
      content = List.copyOf(content);
      Check.requireText(content);
      Objects.requireNonNull(usage, "usage");
    }

    /** Only the answer itself. */
    public String text() {
      return Check.textOf(content);
    }
  }

  /**
   * It wants something done first.
   *
   * @param content everything it said while asking, in order
   */
  record ToolCalls(List<ToolCallContent> content, Usage usage) implements InferenceResult {

    public ToolCalls {
      content = List.copyOf(content);
      if (Exchange.calls(content).isEmpty()) {
        throw new IllegalArgumentException("it called nothing");
      }
      Objects.requireNonNull(usage, "usage");
    }

    public List<ToolCall> calls() {
      return Exchange.calls(content);
    }

    /** For the next call. */
    public Exchange with(List<ToolResult> results) {
      return new Exchange(content, results, List.of());
    }
  }

  /** An answer that ran out of room before its end. */
  record Truncated(List<AnswerContent> content, Usage usage) implements InferenceResult {

    public Truncated {
      content = List.copyOf(content);
      Check.requireText(content);
      Objects.requireNonNull(usage, "usage");
    }

    public String text() {
      return Check.textOf(content);
    }
  }

  /** The model, or its vendor, will not answer this. */
  record Refusal(String reason, Usage usage) implements InferenceResult {
    public Refusal {
      Objects.requireNonNull(reason, "reason");
      Objects.requireNonNull(usage, "usage");
    }
  }

  record Failure(Kind kind, String reason, Usage usage) implements InferenceResult {

    public Failure {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(reason, "reason");
      Objects.requireNonNull(usage, "usage");
    }

    /** What is known, since that decides whether to try again. */
    public enum Kind {
      /** The same request would fail the same way. */
      PERMANENT,
      /** It failed, and might not next time. */
      TRANSIENT,
      /** Nobody knows if the model answered. It may have, and been charged for. */
      UNKNOWN
    }
  }
}
