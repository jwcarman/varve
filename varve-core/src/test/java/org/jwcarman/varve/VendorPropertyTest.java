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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.spi.VendorProperties;

/** A value travels as text, whoever set it. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class VendorPropertyTest {

  private enum Effort {
    LOW,
    HIGH
  }

  private static final VendorProperty<Integer> BUDGET = VendorProperty.ofInteger("acme.budget");
  private static final VendorProperty<Float> HEAT = VendorProperty.ofFloat("acme.heat");
  private static final VendorProperty<Boolean> STRICT = VendorProperty.ofBoolean("acme.strict");
  private static final VendorProperty<Effort> EFFORT =
      VendorProperty.ofEnum("acme.effort", Effort.class);

  private static <T> void comesBack(VendorProperty<T> property, T value, String text) {
    assertThat(property.format(value)).isEqualTo(text);
    assertThat(property.in(Map.of(property.name(), text))).contains(value);
  }

  private static void isTurnedAway(VendorProperty<?> property, String text, String why) {
    var properties = Map.of(property.name(), text);
    assertThatThrownBy(() -> property.in(properties))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(why);
  }

  @Test
  void what_is_written_is_what_is_read() {
    comesBack(BUDGET, 4096, "4096");
    comesBack(HEAT, 0.5f, "0.5");
    comesBack(STRICT, true, "true");
    comesBack(STRICT, false, "false");
    comesBack(EFFORT, Effort.HIGH, "HIGH");
  }

  @Test
  void a_constant_may_be_in_small_letters() {
    assertThat(EFFORT.in(Map.of("acme.effort", "low"))).contains(Effort.LOW);
  }

  @Test
  void one_that_is_not_there_is_empty() {
    assertThat(BUDGET.in(Map.of("acme.heat", "1"))).isEmpty();
  }

  @Test
  void whoever_got_it_wrong_is_told_what_it_may_be() {
    isTurnedAway(BUDGET, "lots", "acme.budget must be an integer, not lots");
    isTurnedAway(HEAT, "warm", "acme.heat must be a number, not warm");
    isTurnedAway(HEAT, "Infinity", "acme.heat must be a number, not Infinity");
    isTurnedAway(HEAT, "NaN", "acme.heat must be a number, not NaN");
    isTurnedAway(STRICT, "yes", "acme.strict must be true or false, not yes");
    isTurnedAway(EFFORT, "extreme", "acme.effort must be one of LOW, HIGH, not extreme");
  }

  @Test
  void a_name_says_whose_it_is() {
    for (String name : new String[] {null, "effort", ".effort"}) {
      assertThatThrownBy(() -> VendorProperty.ofInteger(name))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageEndingWith("does: " + name);
    }
  }

  @Nested
  class For_whoever_implements_a_provider {

    @Test
    void a_call_has_the_last_word() {
      var options = InferenceOptions.of("m").withProperty(EFFORT, Effort.LOW);
      var merged =
          VendorProperties.merged(Map.of("acme.effort", "HIGH", "acme.budget", "1"), options);
      assertThat(merged)
          .containsExactlyInAnyOrderEntriesOf(Map.of("acme.effort", "LOW", "acme.budget", "1"));
      assertThatThrownBy(merged::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void only_its_own_that_nobody_knows_are_unsupported() {
      var properties = Map.of("acme.effort", "LOW", "acme.seed", "42", "other.seed", "42");
      assertThat(VendorProperties.unsupported(properties, "acme.", List.of(BUDGET, EFFORT)))
          .containsExactly("acme.seed");
    }

    @Test
    void those_of_another_vendor_are_a_mistake() {
      VendorProperties.requireOwn(Map.of("acme.effort", "LOW"), "acme.");
      var strange = Map.of("other.seed", "42");
      assertThatThrownBy(() -> VendorProperties.requireOwn(strange, "acme."))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("other.seed is not for this provider, which only reads acme.");
    }
  }
}
