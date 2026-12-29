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
import com.fasterxml.jackson.core.type.TypeReference;
import com.openai.core.JsonValue;
import com.openai.core.ObjectMappers;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jwcarman.varve.Schema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenAI enforces only part of JSON Schema, and only if every property is required and no other is
 * allowed. So a property that was optional becomes one that may be null, and {@code oneOf} becomes
 * {@code anyOf}. A schema that uses anything else is sent as it is, and not enforced.
 */
final class OpenAiSchemas {

  private static final Logger LOG = LoggerFactory.getLogger(OpenAiSchemas.class);
  private static final String NULL = "null";
  private static final String ANY_OF = "anyOf";
  private static final String DEFS = "$defs";
  private static final String PROPERTIES = "properties";
  private static final String REQUIRED = "required";
  private static final String ADDITIONAL_PROPERTIES = "additionalProperties";
  private static final String ITEMS = "items";
  private static final String CONST = "const";
  private static final String TYPE = "type";
  private static final String INTEGER = "integer";

  /** What strict mode is documented to accept, with {@code oneOf} read as {@code anyOf}. */
  static final Set<String> STRICT_KEYWORDS =
      Set.of(
          "$schema",
          DEFS,
          "$ref",
          TYPE,
          PROPERTIES,
          REQUIRED,
          ADDITIONAL_PROPERTIES,
          ITEMS,
          ANY_OF,
          "enum",
          CONST,
          "description",
          "title",
          "format",
          "pattern",
          "minimum",
          "maximum",
          "exclusiveMinimum",
          "exclusiveMaximum",
          "multipleOf",
          "minItems",
          "maxItems");

  private static final String ONE_OF = "oneOf";

  private OpenAiSchemas() {}

  /**
   * A schema as it is to be sent.
   *
   * @param keyword what in it cannot be enforced, if anything
   */
  record Projected(Map<String, JsonValue> schema, Optional<String> keyword) {
    boolean strict() {
      return keyword.isEmpty();
    }
  }

  /** So that it can be enforced, or as it was if it cannot be. */
  static Projected strict(Schema schema) {
    var given = read(schema);
    var keyword = rootRefused(given).or(() -> refused(given));
    if (keyword.isPresent()) {
      LOG.debug("{} cannot be enforced, so this schema is not: {}", keyword.get(), schema.json());
      return new Projected(values(given), keyword);
    }
    return new Projected(values(strict(given)), keyword);
  }

  /** As it is. */
  static Map<String, JsonValue> values(Schema schema) {
    return values(read(schema));
  }

  private static Map<String, JsonValue> values(Map<String, Object> schema) {
    Map<String, JsonValue> values = new LinkedHashMap<>();
    schema.forEach((name, value) -> values.put(name, JsonValue.from(value)));
    return values;
  }

  private static Map<String, Object> read(Schema schema) {
    try {
      return ObjectMappers.jsonMapper().readValue(schema.json(), new TypeReference<>() {});
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("not a JSON Schema: " + schema.json(), e);
    }
  }

  /**
   * Strict mode wants an object at the root. A tool always has one, but an answer can be a list, a
   * string or a sealed type, so the root is checked here and named when it is not an object.
   */
  private static Optional<String> rootRefused(Map<?, ?> schema) {
    if (isObject(schema)) {
      return Optional.empty();
    }
    for (String keyword : List.of(ONE_OF, ANY_OF, "$ref")) {
      if (schema.containsKey(keyword)) {
        return Optional.of(keyword + " at the root");
      }
    }
    Object type = schema.get(TYPE);
    return Optional.of((type == null ? "no type" : String.valueOf(type)) + " at the root");
  }

  private static Optional<String> refused(Map<?, ?> schema) {
    if (schema.containsKey(ANY_OF) && schema.containsKey(ONE_OF)) {
      return Optional.of(ONE_OF);
    }
    for (Map.Entry<?, ?> entry : schema.entrySet()) {
      String keyword = String.valueOf(entry.getKey());
      Object value = entry.getValue();
      boolean known = STRICT_KEYWORDS.contains(keyword) || ONE_OF.equals(keyword);
      if (!known || (ADDITIONAL_PROPERTIES.equals(keyword) && !Boolean.FALSE.equals(value))) {
        return Optional.of(keyword);
      }
      Optional<String> nested = refusedWithin(keyword, value);
      if (nested.isPresent()) {
        return nested;
      }
    }
    return Optional.empty();
  }

  /** What a keyword's own subschemas refuse, for the keywords that hold any. */
  private static Optional<String> refusedWithin(String keyword, Object value) {
    return switch (keyword) {
      case PROPERTIES, DEFS ->
          value instanceof Map<?, ?> named ? firstRefused(named.values()) : Optional.empty();
      case ANY_OF, ONE_OF ->
          value instanceof List<?> branches ? firstRefused(branches) : Optional.empty();
      case ITEMS -> value instanceof Map<?, ?> item ? refused(item) : Optional.empty();
      default -> Optional.empty();
    };
  }

  private static Optional<String> firstRefused(Iterable<?> schemas) {
    for (Object schema : schemas) {
      if (schema instanceof Map<?, ?> map) {
        Optional<String> refused = refused(map);
        if (refused.isPresent()) {
          return refused;
        }
      }
    }
    return Optional.empty();
  }

  private static Map<String, Object> strict(Map<?, ?> schema) {
    Map<String, Object> out = new LinkedHashMap<>();
    schema.forEach((key, value) -> {
      String keyword = String.valueOf(key);
      switch (keyword) {
        case DEFS -> out.put(keyword, eachStrict(value));
        case ITEMS -> out.put(keyword, strictOrSelf(value));
        case ANY_OF, ONE_OF -> out.put(ANY_OF, strictBranches(value));
        default -> out.put(keyword, value);
      }
    });
    if (!out.containsKey(TYPE)) {
      typeOf(out).ifPresent(type -> out.put(TYPE, type));
    }
    if (schema.get(PROPERTIES) instanceof Map<?, ?> properties) {
      putStrictProperties(out, properties, names(schema.get(REQUIRED)));
    } else if (isObject(schema)) {
      out.put(ADDITIONAL_PROPERTIES, false);
    }
    return out;
  }

  /**
   * Every property named in {@code required} and closed to anything else: a property the original
   * left optional admits null instead.
   */
  private static void putStrictProperties(
      Map<String, Object> out, Map<?, ?> properties, Set<String> required) {
    Map<String, Object> rewritten = new LinkedHashMap<>();
    properties.forEach((name, property) -> {
      Object strict = strictOrSelf(property);
      rewritten.put(
          String.valueOf(name),
          required.contains(String.valueOf(name)) ? strict : admittingNull(strict));
    });
    out.put(PROPERTIES, rewritten);
    out.put(REQUIRED, new ArrayList<>(rewritten.keySet()));
    out.put(ADDITIONAL_PROPERTIES, false);
  }

  /**
   * The {@code type} a {@code const} or an {@code enum} implies, for a schema that names none.
   * Strict mode rejects a schema without a {@code type}, and the generator writes a sealed
   * vocabulary's discriminator as a bare {@code const}. An {@code enum} whose values do not share
   * one JSON type is given none: nothing is guessed, and the vendor's own message says what is
   * wrong.
   */
  private static Optional<String> typeOf(Map<String, Object> schema) {
    if (schema.containsKey(CONST)) {
      return jsonType(schema.get(CONST));
    }
    if (schema.get("enum") instanceof List<?> values && !values.isEmpty()) {
      Optional<String> first = jsonType(values.getFirst());
      boolean shared =
          first.isPresent() && values.stream().allMatch(v -> first.equals(jsonType(v)));
      return shared ? first : Optional.empty();
    }
    return Optional.empty();
  }

  private static Optional<String> jsonType(Object value) {
    return switch (value) {
      case String _ -> Optional.of("string");
      case Boolean _ -> Optional.of("boolean");
      case Integer _ -> Optional.of(INTEGER);
      case Long _ -> Optional.of(INTEGER);
      case BigInteger _ -> Optional.of(INTEGER);
      case Number _ -> Optional.of("number");
      case null, default -> Optional.empty();
    };
  }

  private static Object strictBranches(Object branches) {
    return branches instanceof List<?> list
        ? list.stream().map(OpenAiSchemas::strictOrSelf).toList()
        : branches;
  }

  private static Object strictOrSelf(Object schema) {
    return schema instanceof Map<?, ?> map ? strict(map) : schema;
  }

  private static Object eachStrict(Object named) {
    if (!(named instanceof Map<?, ?> map)) {
      return named;
    }
    Map<String, Object> out = new LinkedHashMap<>();
    map.forEach((name, schema) -> out.put(String.valueOf(name), strictOrSelf(schema)));
    return out;
  }

  private static boolean isObject(Map<?, ?> schema) {
    Object type = schema.get(TYPE);
    return "object".equals(type) || (type instanceof List<?> types && types.contains("object"));
  }

  private static Set<String> names(Object required) {
    Set<String> names = new LinkedHashSet<>();
    if (required instanceof List<?> list) {
      list.forEach(name -> names.add(String.valueOf(name)));
    }
    return names;
  }

  /**
   * An optional property, widened so the model can say "nothing" for it: an {@code enum} gains
   * {@code null} among its values (and its type widens with it), a plain {@code type} gains {@code
   * "null"}, and anything else -- a {@code $ref}, a combinator, a {@code const} -- becomes an
   * {@code anyOf} of itself and {@code {"type": "null"}}. A schema that already admits null is left
   * as it was.
   */
  private static Object admittingNull(Object schema) {
    if (!(schema instanceof Map<?, ?> map) || admitsNull(map)) {
      return schema;
    }
    Map<String, Object> out = new LinkedHashMap<>();
    map.forEach((key, value) -> out.put(String.valueOf(key), value));
    if (map.get("enum") instanceof List<?> values) {
      List<Object> widened = new ArrayList<>(values);
      if (!values.contains(null)) {
        widened.add(null);
      }
      out.put("enum", widened);
      widenType(out);
      return out;
    }
    if (!map.containsKey(CONST) && !map.containsKey("$ref") && widenType(out)) {
      return out;
    }
    return Map.of(ANY_OF, List.of(schema, Map.of(TYPE, NULL)));
  }

  /** Adds {@code "null"} to a {@code type}; false when there was no type to widen. */
  private static boolean widenType(Map<String, Object> schema) {
    Object type = schema.get(TYPE);
    if (type instanceof String single) {
      schema.put(TYPE, NULL.equals(single) ? single : List.of(single, NULL));
      return true;
    }
    if (type instanceof List<?> types) {
      List<Object> widened = new ArrayList<>(types);
      if (!types.contains(NULL)) {
        widened.add(NULL);
      }
      schema.put(TYPE, widened);
      return true;
    }
    return false;
  }

  private static boolean admitsNull(Map<?, ?> schema) {
    if (schema.get(ANY_OF) instanceof List<?> branches) {
      return branches.stream()
          .anyMatch(branch -> branch instanceof Map<?, ?> map && NULL.equals(map.get(TYPE)));
    }
    Object type = schema.get(TYPE);
    boolean typeAdmits =
        NULL.equals(type) || (type instanceof List<?> types && types.contains(NULL));
    boolean enumAdmits = !(schema.get("enum") instanceof List<?> values) || values.contains(null);
    return typeAdmits && enumAdmits && !schema.containsKey(CONST);
  }
}
