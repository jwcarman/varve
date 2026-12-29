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

import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Tool;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jwcarman.varve.Schema;

/** JSON Schemas, as Anthropic wants them. */
final class AnthropicSchemas {

  private static final String TYPE = "type";
  private static final String PROPERTIES = "properties";
  private static final String REQUIRED = "required";
  private static final String ADDITIONAL_PROPERTIES = "additionalProperties";

  /** Where a schema may have others inside it: by name, in a list, or just one. */
  private static final Set<String> BY_NAME =
      Set.of(PROPERTIES, "$defs", "definitions", "patternProperties");

  private static final Set<String> IN_A_LIST = Set.of("anyOf", "oneOf", "allOf", "prefixItems");
  private static final Set<String> ONE = Set.of("items", ADDITIONAL_PROPERTIES, "not");

  private AnthropicSchemas() {}

  static Tool.InputSchema arguments(Schema schema) {
    var input = Tool.InputSchema.builder();
    var properties = Tool.InputSchema.Properties.builder();
    read(schema)
        .forEach((name, value) -> {
          switch (name) {
            case TYPE -> {
              // It can only be an object, and says so by itself.
            }
            case PROPERTIES ->
                ((Map<?, ?>) value)
                    .forEach((property, type) ->
                        properties.putAdditionalProperty(
                            String.valueOf(property), JsonValue.from(type)));
            case REQUIRED ->
                input.required(((List<?>) value).stream().map(String::valueOf).toList());
            default -> input.putAdditionalProperty(name, JsonValue.from(value));
          }
        });
    return input.properties(properties.build()).build();
  }

  /** Anthropic turns away an object that does not say that it allows nothing else. */
  static Map<String, JsonValue> answer(Schema schema) {
    Map<String, JsonValue> values = new LinkedHashMap<>();
    closed(read(schema)).forEach((name, value) -> values.put(name, JsonValue.from(value)));
    return values;
  }

  private static Map<String, Object> closed(Map<?, ?> schema) {
    Map<String, Object> closed = new LinkedHashMap<>();
    schema.forEach((key, value) -> {
      String name = String.valueOf(key);
      closed.put(name, closedAt(name, value));
    });
    if ("object".equals(closed.get(TYPE)) || closed.containsKey(PROPERTIES)) {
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
      return schemas.stream().map(AnthropicSchemas::closedIfSchema).toList();
    }
    return ONE.contains(name) ? closedIfSchema(value) : value;
  }

  private static Object closedIfSchema(Object value) {
    return value instanceof Map<?, ?> schema ? closed(schema) : value;
  }

  private static Map<String, Object> read(Schema schema) {
    try {
      return ObjectMappers.jsonMapper().readValue(schema.json(), new TypeReference<>() {});
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("not a JSON Schema: " + schema.json(), e);
    }
  }
}
