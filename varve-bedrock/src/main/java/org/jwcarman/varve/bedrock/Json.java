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

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jwcarman.varve.Schema;
import software.amazon.awssdk.core.document.Document;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Between text and what Amazon's client has instead of it. */
final class Json {

  private static final String PROPERTIES = "properties";
  private static final String ADDITIONAL_PROPERTIES = "additionalProperties";

  /** Where a schema may have others inside it: by name, in a list, or just one. */
  private static final Set<String> BY_NAME =
      Set.of(PROPERTIES, "$defs", "definitions", "patternProperties");

  private static final Set<String> IN_A_LIST = Set.of("anyOf", "oneOf", "allOf", "prefixItems");
  private static final Set<String> ONE = Set.of("items", ADDITIONAL_PROPERTIES, "not");

  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private Json() {}

  /** Nothing, if it is not a JSON object. */
  static Optional<Map<String, Object>> object(String text) {
    try {
      return Optional.ofNullable(MAPPER.readValue(text, new TypeReference<>() {}));
    } catch (JacksonException _) {
      return Optional.empty();
    }
  }

  static String text(Object value) {
    return MAPPER.writeValueAsString(value);
  }

  static Document schema(Schema schema) {
    return document(read(schema));
  }

  /** An object that does not say that it allows nothing else is turned away. */
  static String closed(Schema schema) {
    return text(closed(read(schema)));
  }

  static Document document(Object value) {
    return switch (value) {
      case null -> Document.fromNull();
      case Map<?, ?> map -> {
        var builder = Document.mapBuilder();
        map.forEach((key, each) -> builder.putDocument(String.valueOf(key), document(each)));
        yield builder.build();
      }
      case List<?> list -> Document.fromList(list.stream().map(Json::document).toList());
      case Boolean flag -> Document.fromBoolean(flag);
      case Number number -> Document.fromNumber(number.toString());
      default -> Document.fromString(value.toString());
    };
  }

  static Object value(Document document) {
    if (document.isMap()) {
      Map<String, Object> values = new LinkedHashMap<>();
      document.asMap().forEach((key, each) -> values.put(key, value(each)));
      return values;
    }
    if (document.isList()) {
      return document.asList().stream().map(Json::value).toList();
    }
    if (document.isNumber()) {
      var number = new BigDecimal(document.asNumber().stringValue());
      return number.scale() == 0 ? number.toBigInteger() : number;
    }
    if (document.isBoolean()) {
      return document.asBoolean();
    }
    return document.isNull() ? null : document.asString();
  }

  private static Map<String, Object> read(Schema schema) {
    return object(schema.json())
        .orElseThrow(() -> new IllegalArgumentException("not a JSON Schema: " + schema.json()));
  }

  private static Map<String, Object> closed(Map<?, ?> schema) {
    Map<String, Object> closed = new LinkedHashMap<>();
    schema.forEach((key, value) -> {
      String name = String.valueOf(key);
      closed.put(name, closedAt(name, value));
    });
    if ("object".equals(closed.get("type")) || closed.containsKey(PROPERTIES)) {
      closed.putIfAbsent(ADDITIONAL_PROPERTIES, false);
    }
    return closed;
  }

  private static Object closedAt(String name, Object value) {
    if (BY_NAME.contains(name) && value instanceof Map<?, ?> named) {
      Map<String, Object> each = new LinkedHashMap<>();
      named.forEach((key, schema) -> each.put(String.valueOf(key), closedIfSchema(schema)));
      return each;
    }
    if (IN_A_LIST.contains(name) && value instanceof List<?> schemas) {
      return schemas.stream().map(Json::closedIfSchema).toList();
    }
    return ONE.contains(name) ? closedIfSchema(value) : value;
  }

  private static Object closedIfSchema(Object value) {
    return value instanceof Map<?, ?> schema ? closed(schema) : value;
  }
}
