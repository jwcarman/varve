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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Anthropic's own client says nothing when it finds no credentials, so we do. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class SurroundingsTest {

  @TempDir private Path home;

  @Test
  void with_no_credentials_are_found_out_at_once() {
    var config = config(Map.of("ANTHROPIC_API_KEY", " "), Map.of()).fromEnv();
    assertThatThrownBy(config::build)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ANTHROPIC_API_KEY");
    config.apiKey(" ");
    assertThatThrownBy(config::build).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void do_not_matter_when_a_key_is_given() {
    builds(config(Map.of(), Map.of()).fromEnv().apiKey("none"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ANTHROPIC_API_KEY",
        "ANTHROPIC_AUTH_TOKEN",
        "ANTHROPIC_PROFILE",
        "ANTHROPIC_FEDERATION_RULE_ID",
        "ANTHROPIC_CONFIG_DIR"
      })
  void may_have_them_in_a_variable(String name) {
    builds(config(Map.of(name, "something"), Map.of()).fromEnv());
  }

  @ParameterizedTest
  @ValueSource(strings = {"anthropic.apiKey", "anthropic.authToken"})
  void may_have_them_in_a_property(String name) {
    builds(config(Map.of(), Map.of(name, "something")).fromEnv());
  }

  @Test
  void may_have_them_in_the_files_of_somebody_who_has_signed_in() throws Exception {
    Files.createDirectories(home.resolve(".config/anthropic"));
    builds(config(Map.of(), Map.of("user.home", home.toString())).fromEnv());
    builds(config(Map.of("HOME", home.toString()), Map.of()).fromEnv());
    Files.createDirectory(home.resolve("Anthropic"));
    builds(config(Map.of("APPDATA", home.toString()), Map.of()).fromEnv());
  }

  @Test
  void have_none_where_nobody_has_signed_in() {
    var nowhere = home.toString();
    var config =
        config(Map.of("HOME", nowhere, "APPDATA", nowhere), Map.of("user.home", nowhere)).fromEnv();
    assertThatThrownBy(config::build).isInstanceOf(IllegalStateException.class);
  }

  private static AnthropicProviderConfig config(
      Map<String, String> variables, Map<String, String> properties) {
    return new AnthropicProviderConfig(new Surroundings(variables::get, properties::get));
  }

  private static void builds(AnthropicProviderConfig config) {
    assertThatCode(() -> config.build().close()).doesNotThrowAnyException();
  }
}
