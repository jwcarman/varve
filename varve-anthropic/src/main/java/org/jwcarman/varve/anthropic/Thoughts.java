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

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.RedactedThinkingBlockParam;
import com.anthropic.models.messages.ThinkingBlockParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.Map;
import java.util.Optional;

/** What a model thought. Anthropic wants it back exactly as it was, and can tell if it is not. */
final class Thoughts {

  private static final String TYPE = "type";
  private static final String THINKING = "thinking";
  private static final String SIGNATURE = "signature";
  private static final String REDACTED = "redacted_thinking";
  private static final String DATA = "data";

  private Thoughts() {}

  /** Nothing, if it is not a thought. */
  static Optional<String> written(ContentBlock block) {
    return block
        .thinking()
        .map(it -> Map.of(TYPE, THINKING, THINKING, it.thinking(), SIGNATURE, it.signature()))
        .or(() -> block.redactedThinking().map(it -> Map.of(TYPE, REDACTED, DATA, it.data())))
        .map(Thoughts::json);
  }

  private static String json(Map<String, String> thought) {
    try {
      return ObjectMappers.jsonMapper().writeValueAsString(thought);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Nothing, if Anthropic would not have it back. */
  static Optional<ContentBlockParam> read(String payload) {
    try {
      var json = ObjectMappers.jsonMapper().readTree(payload);
      return switch (json.path(TYPE).asText()) {
        case THINKING ->
            Optional.of(json.path(SIGNATURE).asText())
                .filter(it -> !it.isEmpty())
                .map(signature ->
                    ContentBlockParam.ofThinking(
                        ThinkingBlockParam.builder()
                            .thinking(json.path(THINKING).asText())
                            .signature(signature)
                            .build()));
        case REDACTED ->
            Optional.of(
                ContentBlockParam.ofRedactedThinking(
                    RedactedThinkingBlockParam.builder().data(json.path(DATA).asText()).build()));
        default -> Optional.empty();
      };
    } catch (JsonProcessingException _) {
      return Optional.empty();
    }
  }
}
