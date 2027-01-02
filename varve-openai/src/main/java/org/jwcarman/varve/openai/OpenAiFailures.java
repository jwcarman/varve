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
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.Usage;

/** What it means when OpenAI's client, or the server behind it, says that something went wrong. */
final class OpenAiFailures {

  private static final Set<String> PASSING =
      Set.of("rate_limit_exceeded", "server_error", "server_is_overloaded", "slow_down");

  /** Comes as if it were a rate limit, but waiting does not help. */
  private static final String NO_MONEY = "insufficient_quota";

  /**
   * Groq's, when its model calls a tool that nobody offered, which it may not do next time. It does
   * not always say the code.
   */
  private static final String MADE_UP_CODE = "tool_use_failed";

  private static final String MADE_UP = "not in request.tools";

  /** It is what was asked that is not allowed, and it would not be next time. */
  private static final Set<String> REFUSED =
      Set.of(
          "bio_policy",
          "content_policy_violation",
          "image_content_policy_violation",
          // Azure's, for what was asked. What was answered ends with it instead.
          "content_filter");

  /** Either it is not allowed, or it makes no sense. Only the message says which. */
  private static final String EITHER = "invalid_prompt";

  private static final Set<Integer> TRY_AGAIN = Set.of(408, 409);

  private OpenAiFailures() {}

  static InferenceResult of(OpenAIException e, Usage usage) {
    // The SDK says only that a request failed, and leaves why to the cause.
    String reason =
        e.getCause() == null
            ? String.valueOf(e.getMessage())
            : e.getMessage() + ": " + e.getCause();
    if (e instanceof OpenAIServiceException it && refused(code(it), reason)) {
      return new Refusal(reason, usage);
    }
    return new Failure(madeUp(e, reason) ? Kind.TRANSIENT : kind(e), reason, usage);
  }

  /** The vendor's code, or the status, or what the client calls it. */
  static String type(OpenAIException e) {
    if (e instanceof OpenAIServiceException it) {
      String code = code(it);
      if (!code.isBlank()) {
        return code;
      }
      if (it.statusCode() >= 400) {
        return String.valueOf(it.statusCode());
      }
    }
    return e.getClass().getName();
  }

  private static boolean madeUp(OpenAIException e, String reason) {
    return reason.contains(MADE_UP)
        || e instanceof OpenAIServiceException it && code(it).equals(MADE_UP_CODE);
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
  static InferenceResult of(String code, String message, Usage usage) {
    String reason = code + ": " + message;
    return refused(code, message)
        ? new Refusal(reason, usage)
        : new Failure(kind(code), reason, usage);
  }

  private static boolean refused(String code, String message) {
    return REFUSED.contains(code)
        || code.equals(EITHER) && message.toLowerCase(Locale.ROOT).contains("policy");
  }

  private static Kind kind(String code) {
    return PASSING.contains(code) ? Kind.TRANSIENT : Kind.PERMANENT;
  }
}
