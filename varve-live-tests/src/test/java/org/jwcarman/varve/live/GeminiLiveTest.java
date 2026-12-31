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
import org.jwcarman.varve.gemini.GeminiProperties;
import org.jwcarman.varve.gemini.GeminiProvider;
import org.jwcarman.varve.gemini.GeminiThinkingLevel;

@EnabledIf("asked")
class GeminiLiveTest extends LiveChecks {

  static boolean asked() {
    return asked("GEMINI_API_KEY", "GOOGLE_API_KEY");
  }

  @Override
  GeminiProvider connect() {
    return GeminiProvider.of(config -> config.fromEnv().timeout(Duration.ofMinutes(5)));
  }

  @Override
  String model() {
    return model("gemini", "gemini-3.8-flash");
  }

  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return options.withProperty(GeminiProperties.THINKING_LEVEL, GeminiThinkingLevel.HIGH);
  }
}
