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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.openai.core.ObjectMappers;
import com.openai.models.responses.ResponseReasoningItem;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A model's private reasoning, which only OpenAI can read, and only if it is given back whole. */
final class ResponsesReasoning {

  private static final String ENCRYPTED = "encrypted";

  /** What is kept of it. */
  private record Kept(String id, String encrypted, List<String> summary) {}

  private ResponsesReasoning() {}

  /** Nothing, if there is nothing in it that could be given back. */
  static Optional<String> written(ResponseReasoningItem item) {
    return item.encryptedContent()
        .map(encrypted ->
            json(
                new Kept(
                    item.idOrThrow(),
                    encrypted,
                    item.summary().orElseGet(List::of).stream()
                        .map(ResponseReasoningItem.Summary::textOrThrow)
                        .toList())));
  }

  private static String json(Kept kept) {
    try {
      return ObjectMappers.jsonMapper()
          .writeValueAsString(
              Map.of("id", kept.id(), ENCRYPTED, kept.encrypted(), "summary", kept.summary()));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Nothing, if it is something else of the same vendor's. */
  static Optional<ResponseReasoningItem> read(String payload) {
    try {
      var json = ObjectMappers.jsonMapper().readTree(payload);
      if (!json.path("id").isTextual() || !json.path(ENCRYPTED).isTextual()) {
        return Optional.empty();
      }
      List<ResponseReasoningItem.Summary> summary =
          json.path("summary")
              .valueStream()
              .map(it -> ResponseReasoningItem.Summary.builder().text(it.asText()).build())
              .toList();
      return Optional.of(
          ResponseReasoningItem.builder()
              .id(json.get("id").asText())
              .encryptedContent(json.get(ENCRYPTED).asText())
              .summary(summary)
              .build());
    } catch (JsonProcessingException _) {
      return Optional.empty();
    }
  }
}
