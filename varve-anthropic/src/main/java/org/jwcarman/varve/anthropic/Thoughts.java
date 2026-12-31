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
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RedactedThinkingBlockParam;
import com.anthropic.models.messages.ThinkingBlockParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Optional;
import java.util.stream.StreamSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What a model thought. Anthropic wants it back exactly as it was, and can tell if it is not. */
final class Thoughts {

  private static final Logger LOG = LoggerFactory.getLogger(Thoughts.class);

  /** Something before the thought is not as it was. Any other reason is nobody's mistake. */
  private static final String CHANGED = "prefix_binding_mismatch";

  private static final String TYPE = "type";
  private static final String THINKING = "thinking";
  private static final String SIGNATURE = "signature";
  private static final String REDACTED = "redacted_thinking";
  private static final String DATA = "data";

  private Thoughts() {}

  /**
   * Otherwise nobody would notice, since the model still answers, only without what it had worked
   * out.
   *
   * @param expected whether that is what was going to happen
   */
  static void tellOfDropped(Message message, boolean expected) {
    var dropped = message._additionalProperties().get("input_transformations");
    if (dropped == null || expected) {
      return;
    }
    var changed =
        StreamSupport.stream(dropped.convert(JsonNode.class).spliterator(), false)
            .filter(it -> it.path(TYPE).asText().equals("thinking_dropped"))
            .filter(it -> it.path("reason").asText().equals(CHANGED))
            .map(it -> it.path("path").asText())
            .toList();
    if (!changed.isEmpty()) {
      LOG.warn(
          "Anthropic dropped {} of the model's earlier thoughts, the first at {}, because something"
              + " before it has changed since. Until a turn is over, leave the instructions, the"
              + " tools and all that was said as they were.",
          changed.size(),
          changed.getFirst());
    }
  }

  /**
   * Nothing, if it is not a thought, or is not signed. Anthropic signs them all, and has none back
   * that is not, but some servers that imitate it do not.
   */
  static Optional<String> written(ContentBlock block) {
    return block
        .thinking()
        .flatMap(it ->
            it._signature()
                .asString()
                .filter(signature -> !signature.isEmpty())
                .map(signature ->
                    Map.of(TYPE, THINKING, THINKING, it.thinking(), SIGNATURE, signature)))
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
