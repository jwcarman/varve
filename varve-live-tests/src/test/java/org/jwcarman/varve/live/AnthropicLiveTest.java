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
import org.junit.jupiter.api.condition.EnabledIf;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.anthropic.AnthropicEffort;
import org.jwcarman.varve.anthropic.AnthropicProperties;
import org.jwcarman.varve.anthropic.AnthropicProvider;

@EnabledIf("asked")
class AnthropicLiveTest extends LiveChecks {

  static boolean asked() {
    return asked("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_PROFILE");
  }

  @Override
  AnthropicProvider connect() {
    return AnthropicProvider.of(config -> config.fromEnv().timeout(Duration.ofMinutes(5)));
  }

  @Override
  String model() {
    return model("anthropic", "claude-opus-5-6");
  }

  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return options.withProperty(AnthropicProperties.EFFORT, AnthropicEffort.HIGH);
  }
}
