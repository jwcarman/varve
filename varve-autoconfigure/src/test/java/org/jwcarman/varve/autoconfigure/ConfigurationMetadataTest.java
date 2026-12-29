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
package org.jwcarman.varve.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** An editor completes an application's configuration from this. Nothing keeps it right but us. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ConfigurationMetadataTest {

  private static final Pattern SUGGESTED = Pattern.compile("\"value\": \"([^\"]+)\"");

  @Test
  void suggests_every_preset_and_names_the_type_of_its_settings() throws IOException {
    String metadata;
    try (var in = getClass().getResourceAsStream("/META-INF/spring-configuration-metadata.json")) {
      metadata = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    assertThat(SUGGESTED.matcher(metadata).results().map(it -> it.group(1)))
        .containsExactlyElementsOf(Preset.ALL.stream().map(Preset::id).toList());
    assertThat(metadata)
        .contains(
            "\"name\": \"" + ProviderCatalogue.PREFIX + "\"",
            "java.util.Map<java.lang.String," + ProviderSettings.class.getName() + ">");
  }
}
