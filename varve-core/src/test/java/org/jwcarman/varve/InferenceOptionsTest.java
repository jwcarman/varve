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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

@DisplayNameGeneration(ReplaceUnderscores.class)
class InferenceOptionsTest {

  private static final InferenceOptions PLAIN = InferenceOptions.of("some-model");
  private static final Schema SHAPE = new Schema("{}");

  @Test
  void a_model_is_all_it_takes() {
    assertThat(InferenceOptions.of("some-model"))
        .isEqualTo(
            new InferenceOptions(
                "some-model", ToolChoice.AUTO, Optional.empty(), OptionalInt.empty(), Map.of()));
    assertThatThrownBy(() -> InferenceOptions.of(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("a model is needed");
  }

  @Test
  void each_thing_said_leaves_the_others_as_they_were() {
    var all =
        PLAIN
            .withToolChoice(ToolChoice.REQUIRED)
            .withAnswerSchema(SHAPE)
            .withMaxOutputTokens(100)
            .withProperty(VendorProperty.ofInteger("acme.budget"), 5)
            .withProperty("acme.effort", "low");
    assertThat(all)
        .isEqualTo(
            new InferenceOptions(
                "some-model",
                ToolChoice.REQUIRED,
                Optional.of(SHAPE),
                OptionalInt.of(100),
                Map.of("acme.budget", "5", "acme.effort", "low")));
    assertThat(PLAIN).as("untouched").isEqualTo(InferenceOptions.of("some-model"));
    assertThat(all.withToolChoice(ToolChoice.ANSWER).properties()).isEqualTo(all.properties());
  }

  @Test
  void a_property_needs_an_owner_and_a_value() {
    assertThatThrownBy(() -> PLAIN.withProperty("effort", "low"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PLAIN.withProperty("acme.effort", ""))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("a value for acme.effort is needed");
  }

  @Test
  void nobody_can_change_its_properties_afterwards() {
    var given = new LinkedHashMap<>(Map.of("acme.effort", "low"));
    var options =
        new InferenceOptions("m", ToolChoice.AUTO, Optional.empty(), OptionalInt.empty(), given);
    given.clear();
    var properties = options.properties();
    assertThat(properties).containsEntry("acme.effort", "low");
    assertThatThrownBy(properties::clear).isInstanceOf(UnsupportedOperationException.class);
  }
}
