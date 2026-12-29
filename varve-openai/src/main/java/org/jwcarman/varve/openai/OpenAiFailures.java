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

import com.openai.errors.InternalServerException;
import com.openai.errors.OpenAIException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIRetryableException;
import com.openai.errors.OpenAIServiceException;
import com.openai.errors.RateLimitException;
import com.openai.errors.SseException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.Usage;

/** What it means when OpenAI's client, or the server behind it, says that something went wrong. */
final class OpenAiFailures {

  private static final Set<String> PASSING =
      Set.of("rate_limit_exceeded", "server_error", "server_is_overloaded", "slow_down");

  /** Comes as if it were a rate limit, but waiting does not help. */
  private static final String NO_MONEY = "insufficient_quota";

  private static final Set<Integer> TRY_AGAIN = Set.of(408, 409);

  private OpenAiFailures() {}

  static Failure of(OpenAIException e, Usage usage) {
    // The SDK says only that a request failed, and leaves why to the cause.
    String reason = e.getCause() == null ? e.getMessage() : e.getMessage() + ": " + e.getCause();
    return new Failure(kind(e), String.valueOf(reason), usage);
  }

  private static Kind kind(OpenAIException e) {
    return switch (e) {
      case OpenAIServiceException it when code(it).equals(NO_MONEY) -> Kind.PERMANENT;
      case RateLimitException _, InternalServerException _, OpenAIRetryableException _ ->
          Kind.TRANSIENT;
      // Said halfway through an answer, so the status is that of a success.
      case SseException it -> kind(code(it));
      case OpenAIServiceException it when TRY_AGAIN.contains(it.statusCode()) -> Kind.TRANSIENT;
      // It said that all went well, but not in a way that anybody can read.
      case OpenAIInvalidDataException _ -> Kind.UNKNOWN;
      case OpenAIIoException _ -> Kind.UNKNOWN;
      default -> Kind.PERMANENT;
    };
  }

  /** Asking for one that is not there is an error to the SDK, instead of an answer. */
  private static String code(OpenAIServiceException e) {
    return said(e::code).or(() -> said(e::type)).orElse("");
  }

  private static Optional<String> said(Supplier<Optional<String>> part) {
    try {
      return part.get();
    } catch (OpenAIInvalidDataException _) {
      return Optional.empty();
    }
  }

  /** For an error that arrives as if it were an answer. */
  static Failure of(String code, String message, Usage usage) {
    return new Failure(kind(code), code + ": " + message, usage);
  }

  private static Kind kind(String code) {
    return PASSING.contains(code) ? Kind.TRANSIENT : Kind.PERMANENT;
  }
}
