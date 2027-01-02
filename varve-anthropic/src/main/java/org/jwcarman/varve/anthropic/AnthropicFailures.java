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

import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicRetryableException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.InternalServerException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.SseException;
import com.anthropic.models.ErrorType;
import java.util.Optional;
import java.util.Set;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.Usage;

/** What it means when Anthropic's client says that something went wrong. */
final class AnthropicFailures {

  private static final Set<ErrorType> PASSING =
      Set.of(
          ErrorType.RATE_LIMIT_ERROR,
          ErrorType.OVERLOADED_ERROR,
          ErrorType.TIMEOUT_ERROR,
          ErrorType.API_ERROR);

  private static final Set<Integer> TRY_AGAIN = Set.of(408, 409);

  private AnthropicFailures() {}

  static Failure of(AnthropicException e, Usage usage) {
    // The SDK says only that a request failed, and leaves why to the cause.
    String reason = e.getCause() == null ? e.getMessage() : e.getMessage() + ": " + e.getCause();
    return new Failure(kind(e), String.valueOf(reason), usage);
  }

  private static Kind kind(AnthropicException e) {
    return switch (e) {
      case RateLimitException _, InternalServerException _, AnthropicRetryableException _ ->
          Kind.TRANSIENT;
      // Said halfway through an answer, so the status is that of a success.
      case SseException it when type(it).filter(PASSING::contains).isPresent() -> Kind.TRANSIENT;
      case AnthropicServiceException it when TRY_AGAIN.contains(it.statusCode()) -> Kind.TRANSIENT;
      // It said that all went well, but not in a way that anybody can read.
      case AnthropicInvalidDataException _ -> Kind.UNKNOWN;
      case AnthropicIoException _ -> Kind.UNKNOWN;
      default -> Kind.PERMANENT;
    };
  }

  /** What Anthropic calls it, or the status, or what the client calls it. */
  static String name(AnthropicException e) {
    if (e instanceof AnthropicServiceException it) {
      var type = type(it).map(ErrorType::asString).filter(name -> !name.isBlank());
      if (type.isPresent()) {
        return type.get();
      }
      if (it.statusCode() >= 400) {
        return String.valueOf(it.statusCode());
      }
    }
    return e.getClass().getName();
  }

  private static Optional<ErrorType> type(AnthropicServiceException e) {
    try {
      return e.type();
    } catch (AnthropicInvalidDataException _) {
      return Optional.empty();
    }
  }
}
