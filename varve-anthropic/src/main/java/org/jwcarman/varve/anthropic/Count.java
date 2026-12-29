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

import com.anthropic.core.JsonField;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageDeltaUsage;
import com.anthropic.models.messages.OutputTokensDetails;
import java.util.OptionalInt;
import org.jwcarman.varve.Usage;

/**
 * Tokens used so far. Anthropic counts what came from a cache, and what went into one, apart from
 * the rest of the input. {@link Usage} does not, so they are added up here.
 */
final class Count {

  private String model;
  private OptionalInt fresh = OptionalInt.empty();
  private OptionalInt cacheRead = OptionalInt.empty();
  private OptionalInt cacheWrite = OptionalInt.empty();
  private OptionalInt output = OptionalInt.empty();
  private OptionalInt reasoning = OptionalInt.empty();

  Count(String asked) {
    this.model = asked;
  }

  static Usage of(Message message) {
    var count = new Count(message.model().asString());
    count.began(message);
    return count.usage();
  }

  /** A stream begins with a message that has nothing in it yet. */
  void began(Message message) {
    model = message.model().asString();
    message
        ._usage()
        .asKnown()
        .ifPresent(it -> {
          fresh = known(it._inputTokens(), fresh);
          cacheRead = known(it._cacheReadInputTokens(), cacheRead);
          cacheWrite = known(it._cacheCreationInputTokens(), cacheWrite);
          output = known(it._outputTokens(), output);
          reasoning = thoughts(it._outputTokensDetails(), reasoning);
        });
  }

  /** Totals, and not what has been added since. */
  void now(MessageDeltaUsage usage) {
    fresh = known(usage._inputTokens(), fresh);
    cacheRead = known(usage._cacheReadInputTokens(), cacheRead);
    cacheWrite = known(usage._cacheCreationInputTokens(), cacheWrite);
    output = known(usage._outputTokens(), output);
    reasoning = thoughts(usage._outputTokensDetails(), reasoning);
  }

  /** If the input is known and a cache is not mentioned, none was used. */
  Usage usage() {
    if (fresh.isEmpty()) {
      return new Usage(model, fresh, output, cacheRead, cacheWrite, reasoning);
    }
    int read = cacheRead.orElse(0);
    int written = cacheWrite.orElse(0);
    return new Usage(
        model,
        OptionalInt.of(fresh.getAsInt() + read + written),
        output,
        OptionalInt.of(read),
        OptionalInt.of(written),
        reasoning);
  }

  private static OptionalInt thoughts(
      JsonField<OutputTokensDetails> details, OptionalInt otherwise) {
    return details.asKnown().map(it -> known(it._thinkingTokens(), otherwise)).orElse(otherwise);
  }

  /** One that makes no sense is left out, since the answer is still good. */
  private static OptionalInt known(JsonField<Long> tokens, OptionalInt otherwise) {
    return tokens
        .asKnown()
        .filter(it -> it >= 0 && it <= Integer.MAX_VALUE)
        .map(it -> OptionalInt.of(it.intValue()))
        .orElse(otherwise);
  }
}
