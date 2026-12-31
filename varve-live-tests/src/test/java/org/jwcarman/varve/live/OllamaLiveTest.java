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

import java.util.Map;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Against Ollama on this computer, which costs nothing. The model is told the shape of its answer,
 * unless it is asked to be made to keep to it, to find out if one can.
 */
@EnabledIfSystemProperty(named = "live.ollama.model", matches = ".+")
class OllamaLiveTest extends PresetLiveChecks {

  private static final boolean TOLD =
      !"false".equals(System.getProperty("live.ollama.shape-in-instructions"));

  OllamaLiveTest() {
    super("ollama", "");
  }

  @Override
  Map<String, Object> settings() {
    return Map.of(
        "varve.providers.ollama.enabled",
        true,
        "varve.providers.ollama.shape-in-instructions",
        TOLD);
  }

  @Override
  String model() {
    return System.getProperty("live.ollama.model");
  }

  @Override
  boolean enforcesShapes() {
    return !TOLD;
  }
}
