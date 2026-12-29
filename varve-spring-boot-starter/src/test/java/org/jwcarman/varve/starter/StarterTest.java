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
package org.jwcarman.varve.starter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.openai.OpenAiChatProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/** An application that adds the starter, the module of a vendor, and nothing else. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class StarterTest {

  @EnableAutoConfiguration
  static class Application {}

  @Test
  void brings_the_providers_that_are_configured() {
    try (var context =
        SpringApplication.run(Application.class, "--varve.providers.ollama.enabled=true")) {
      assertThat(context.getBeansOfType(InferenceProvider.class))
          .hasEntrySatisfying("ollama", it -> assertThat(it).isInstanceOf(OpenAiChatProvider.class))
          .hasSize(1);
    }
  }
}
