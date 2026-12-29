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
package org.jwcarman.varve;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Something only one vendor has a setting for: its full name, and what its value may be.
 *
 * <p>A value always travels as text, so one set in code and one set in a file are the same thing.
 *
 * @param name begins with the vendor's prefix: {@code openai.reasoning.effort}
 * @param accepts in words, for whoever got it wrong
 */
public record VendorProperty<T>(
    String name, String accepts, Function<String, T> parser, Function<T, String> formatter) {

  public VendorProperty {
    requirePrefix(name);
  }

  public static VendorProperty<Integer> ofInteger(String name) {
    return new VendorProperty<>(name, "an integer", Integer::valueOf, String::valueOf);
  }

  public static VendorProperty<Float> ofFloat(String name) {
    return new VendorProperty<>(
        name,
        "a number",
        text -> {
          float value = Float.parseFloat(text);
          if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(text);
          }
          return value;
        },
        String::valueOf);
  }

  public static VendorProperty<Boolean> ofBoolean(String name) {
    return new VendorProperty<>(
        name,
        "true or false",
        text ->
            switch (text) {
              case "true" -> true;
              case "false" -> false;
              default -> throw new IllegalArgumentException(text);
            },
        String::valueOf);
  }

  /** Written as the constant's name, and read ignoring case. */
  public static <E extends Enum<E>> VendorProperty<E> ofEnum(String name, Class<E> type) {
    return new VendorProperty<>(
        name,
        Arrays.stream(type.getEnumConstants())
            .map(Enum::name)
            .collect(Collectors.joining(", ", "one of ", "")),
        text -> Enum.valueOf(type, text.toUpperCase(Locale.ROOT)),
        Enum::name);
  }

  /**
   * Its value, if it has one there.
   *
   * @throws IllegalArgumentException if it has one that is not acceptable
   */
  public Optional<T> in(Map<String, String> properties) {
    String text = properties.get(name);
    if (text == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(parser.apply(text));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(name + " must be " + accepts + ", not " + text, e);
    }
  }

  public String format(T value) {
    return formatter.apply(value);
  }

  static void requirePrefix(String name) {
    if (name == null || name.indexOf('.') <= 0) {
      throw new IllegalArgumentException(
          "a property begins with whose it is, as openai.reasoning.effort does: " + name);
    }
  }
}
