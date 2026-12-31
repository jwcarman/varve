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
package org.jwcarman.varve.live;

import java.time.Duration;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.openai.OpenAiChatProvider;

/** Against LM Studio on this computer, which costs nothing. */
@EnabledIfSystemProperty(named = "live.lmstudio.model", matches = ".+")
class LmStudioLiveTest extends LiveChecks {

  @Override
  OpenAiChatProvider connect() {
    return OpenAiChatProvider.of(config ->
        config
            .apiKey("none")
            .baseUrl("http://localhost:1234/v1")
            .vendor("lmstudio")
            .shapeInInstructions()
            .timeout(Duration.ofMinutes(5)));
  }

  @Override
  String model() {
    return System.getProperty("live.lmstudio.model");
  }

  /** It decides by itself. */
  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return options;
  }

  /** Chat completions never say what the model thought. */
  @Override
  boolean givesThoughtsBack() {
    return false;
  }

  /** The model is told the shape, or it would stop calling tools. */
  @Override
  boolean enforcesShapes() {
    return false;
  }

  @Override
  @Test
  @Disabled("it does not say what it remembered")
  void remembers_the_beginning_of_a_conversation() {
    super.remembers_the_beginning_of_a_conversation();
  }
}
