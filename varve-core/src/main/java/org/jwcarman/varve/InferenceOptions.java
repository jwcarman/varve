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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * How to run the model. Everything the model gets to know is in the {@link InferenceContext}.
 *
 * @param model as its vendor names it
 * @param answerSchema the shape its answer must have, or none for ordinary prose
 * @param properties what only one vendor has a setting for. It may hold those of several, since
 *     each reads only its own.
 */
public record InferenceOptions(
    String model,
    ToolChoice toolChoice,
    Optional<Schema> answerSchema,
    OptionalInt maxOutputTokens,
    Map<String, String> properties) {

  public InferenceOptions {
    Check.required(model, "a model");
    Objects.requireNonNull(toolChoice, "toolChoice");
    Objects.requireNonNull(answerSchema, "answerSchema");
    Objects.requireNonNull(maxOutputTokens, "maxOutputTokens");
    properties.forEach((name, value) -> {
      VendorProperty.requirePrefix(name);
      Check.required(value, "a value for " + name);
    });
    properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
  }

  public static InferenceOptions of(String model) {
    return new InferenceOptions(
        model, ToolChoice.AUTO, Optional.empty(), OptionalInt.empty(), Map.of());
  }

  public InferenceOptions withToolChoice(ToolChoice choice) {
    return new InferenceOptions(model, choice, answerSchema, maxOutputTokens, properties);
  }

  public InferenceOptions withAnswerSchema(Schema shape) {
    return new InferenceOptions(model, toolChoice, Optional.of(shape), maxOutputTokens, properties);
  }

  public InferenceOptions withMaxOutputTokens(int most) {
    return new InferenceOptions(model, toolChoice, answerSchema, OptionalInt.of(most), properties);
  }

  public <T> InferenceOptions withProperty(VendorProperty<T> property, T value) {
    return withProperty(property.name(), property.format(value));
  }

  /** By name, as in a file. */
  public InferenceOptions withProperty(String name, String value) {
    Map<String, String> more = new LinkedHashMap<>(properties);
    more.put(name, value);
    return new InferenceOptions(model, toolChoice, answerSchema, maxOutputTokens, more);
  }
}
