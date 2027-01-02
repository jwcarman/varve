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

import java.util.Set;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.Usage;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.services.bedrockruntime.model.InternalServerException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelErrorException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelNotReadyException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelStreamErrorException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelTimeoutException;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceUnavailableException;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;

/** What it means when Amazon's client says that something went wrong. */
final class BedrockFailures {

  private static final Set<Integer> TRY_AGAIN = Set.of(408, 409, 429);

  private BedrockFailures() {}

  static Failure of(Throwable e, Usage usage) {
    return new Failure(kind(e), String.valueOf(e.getMessage()), usage);
  }

  /** What Amazon calls it, or the status, or what the client calls it. */
  static String name(Throwable e) {
    if (e instanceof AwsServiceException it
        && it.awsErrorDetails() != null
        && it.awsErrorDetails().errorCode() != null) {
      return it.awsErrorDetails().errorCode();
    }
    return e instanceof SdkServiceException it && it.statusCode() >= 400
        ? String.valueOf(it.statusCode())
        : e.getClass().getName();
  }

  /** By name first, as one said halfway through an answer has the status of a success. */
  private static Kind kind(Throwable e) {
    return switch (e) {
      case ThrottlingException _,
          ServiceUnavailableException _,
          InternalServerException _,
          ModelStreamErrorException _,
          ModelErrorException _,
          ModelTimeoutException _,
          ModelNotReadyException _ ->
          Kind.TRANSIENT;
      case SdkServiceException it
          when TRY_AGAIN.contains(it.statusCode()) || it.statusCode() >= 500 ->
          Kind.TRANSIENT;
      case SdkServiceException _ -> Kind.PERMANENT;
      // It was never reached, or never heard from again, or not understood.
      default -> Kind.UNKNOWN;
    };
  }
}
