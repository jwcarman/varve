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

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.Block.VendorData;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningTextBlock;

/**
 * What a model thought. It goes back exactly as it was, and only to the model whose thought it is,
 * since Bedrock has models of many makers and none can read another's.
 */
final class Thoughts {

  private static final String MODEL = "model";
  private static final String TEXT = "text";
  private static final String SIGNATURE = "signature";
  private static final String REDACTED = "redacted";

  private Thoughts() {}

  static VendorData written(String model, ReasoningContentBlock thought) {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put(MODEL, model);
    if (thought.redactedContent() != null) {
      values.put(
          REDACTED,
          Base64.getEncoder().encodeToString(thought.redactedContent().asByteArrayUnsafe()));
    } else if (thought.reasoningText() != null) {
      values.put(TEXT, orEmpty(thought.reasoningText().text()));
      values.put(SIGNATURE, orEmpty(thought.reasoningText().signature()));
    }
    return new VendorData(BedrockProvider.VENDOR, Json.text(values));
  }

  private static String orEmpty(String text) {
    return text == null ? "" : text;
  }

  /** Nothing, if the model would not have it back. One that is not signed is never accepted. */
  static Optional<ReasoningContentBlock> read(String model, VendorData data) {
    if (!data.vendor().equals(BedrockProvider.VENDOR)) {
      return Optional.empty();
    }
    return Json.object(data.payload())
        .filter(it -> model.equals(it.get(MODEL)))
        .flatMap(Thoughts::block);
  }

  private static Optional<ReasoningContentBlock> block(Map<String, Object> values) {
    if (values.get(REDACTED) instanceof String redacted) {
      return Optional.of(
          ReasoningContentBlock.fromRedactedContent(
              SdkBytes.fromByteArray(Base64.getDecoder().decode(redacted))));
    }
    if (values.get(TEXT) instanceof String text
        && values.get(SIGNATURE) instanceof String signature
        && !signature.isEmpty()) {
      return Optional.of(
          ReasoningContentBlock.fromReasoningText(
              ReasoningTextBlock.builder().text(text).signature(signature).build()));
    }
    return Optional.empty();
  }
}
