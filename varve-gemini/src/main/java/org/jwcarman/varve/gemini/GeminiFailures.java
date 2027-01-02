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

import com.google.genai.errors.ApiException;
import com.google.genai.gaos.models.interactions.Error;
import java.util.Set;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.observation.InferenceObservation;

/** What it means when Google says that something went wrong. */
final class GeminiFailures {

  private static final Set<String> REFUSED =
      Set.of(
          "safety",
          "jailbreak",
          "recitation",
          "language",
          "prohibited_content",
          "spii",
          "blocklist",
          "image_safety",
          "image_prohibited_content",
          "image_recitation",
          "content_blocked");

  /** Among them are slips of the model, which it may not make again. */
  private static final Set<String> TRY_AGAIN =
      Set.of(
          "malformed_function_call",
          "malformed_tool_call",
          "unexpected_tool_call",
          "aborted",
          "rate_limit_exceeded",
          "quota_exceeded",
          "too_many_requests",
          "api_error",
          "internal_server_error",
          "bad_gateway",
          "service_unavailable",
          "deadline_exceeded",
          "gateway_timeout");

  private static final Set<String> NEVER =
      Set.of(
          "invalid_request",
          "failed_precondition",
          "out_of_range",
          "parameter_unknown",
          "authentication",
          "payment_required",
          "permission_denied",
          "not_found",
          "model_not_found",
          "already_exists",
          "unimplemented",
          "too_many_tool_calls",
          "missing_thought_signature");

  private GeminiFailures() {}

  /** Said in an answer, where there is no status to go by. */
  static InferenceResult of(Error error, Usage usage) {
    String code = error.code().orElse("");
    return read(
        code, code + ": " + error.message().orElse("it gave no reason"), Kind.UNKNOWN, usage);
  }

  static InferenceResult of(Exception e, Usage usage) {
    // The client may say only that a request failed, and leave why to the cause.
    String reason = e.getCause() == null ? e.getMessage() : e.getMessage() + ": " + e.getCause();
    return e instanceof ApiException it
        ? read(String.valueOf(it.status()), String.valueOf(reason), kind(it.code()), usage)
        // Nobody answered, or not in a way that anybody can read.
        : new Failure(Kind.UNKNOWN, String.valueOf(reason), usage);
  }

  /** What Google calls it, or the status, or what the client calls it. */
  static String name(Exception e) {
    if (e instanceof ApiException it) {
      if (it.status() != null && !it.status().isBlank()) {
        return it.status();
      }
      if (it.code() >= 400) {
        return String.valueOf(it.code());
      }
    }
    return e.getClass().getName();
  }

  /** Said in an answer. That the model would not is no error there. */
  static void tell(InferenceObservation seen, Error error) {
    error
        .code()
        .filter(it -> !it.isBlank())
        .ifPresent(code -> {
          if (REFUSED.contains(code)) {
            seen.finishReason(code);
          } else {
            seen.errorType(code);
          }
        });
  }

  private static InferenceResult read(String code, String reason, Kind otherwise, Usage usage) {
    if (REFUSED.contains(code)) {
      return new Refusal(reason, usage);
    }
    if (TRY_AGAIN.contains(code)) {
      return new Failure(Kind.TRANSIENT, reason, usage);
    }
    return new Failure(NEVER.contains(code) ? Kind.PERMANENT : otherwise, reason, usage);
  }

  private static Kind kind(int status) {
    if (status < 400) {
      // It worked, but what came back cannot be read.
      return Kind.UNKNOWN;
    }
    return Set.of(408, 409, 429).contains(status) || status >= 500
        ? Kind.TRANSIENT
        : Kind.PERMANENT;
  }
}
