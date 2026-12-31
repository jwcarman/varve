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

import com.openai.core.JsonField;
import com.openai.core.JsonValue;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What a model said and what it thought. OpenAI sends only what it said, as one string. Mistral
 * sends a list of both while its model thinks, and a string after that.
 */
record Said(String text, String thought) {

  static Said of(JsonField<String> content) {
    return content
        .asArray()
        .map(parts -> new Said(text(parts), thought(parts)))
        .orElseGet(() -> new Said(content.asString().orElse(""), ""));
  }

  /** Whether it has to be put into the one string that OpenAI's client can read. */
  static boolean inParts(JsonField<String> content) {
    return content.asArray().isPresent();
  }

  /** Only what says that it is text. Anything else, such as a reference, is not read. */
  private static String text(List<JsonValue> parts) {
    return about(parts, "text").flatMap(it -> it.asString().stream()).collect(Collectors.joining());
  }

  private static String thought(List<JsonValue> parts) {
    return about(parts, "thinking")
        .flatMap(it -> it.asArray().stream())
        .map(Said::text)
        .collect(Collectors.joining());
  }

  /** Each part has what it is about in a field with the name of its type. */
  private static Stream<JsonField<?>> about(List<JsonValue> parts, String type) {
    return parts.stream()
        .flatMap(it -> fields(it).stream())
        .filter(
            it -> field(it, "type").flatMap(JsonField::asString).filter(type::equals).isPresent())
        .flatMap(it -> field(it, type).stream());
  }

  /** The SDK's values extend a raw type, which would lose what is in them. */
  private static Optional<Map<String, JsonValue>> fields(JsonField<?> part) {
    return part.asObject();
  }

  private static Optional<JsonField<?>> field(Map<String, JsonValue> part, String name) {
    return Optional.ofNullable(part.get(name));
  }
}
