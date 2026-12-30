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

import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;

/** One key for many models. Nobody in China serves any of these. */
@EnabledIf("asked")
@ParameterizedClass
@MethodSource("models")
class OpenRouterLiveTest extends PresetLiveChecks {

  private final String model;

  OpenRouterLiveTest(String model) {
    super("openrouter", "OPENROUTER_API_KEY");
    this.model = model;
  }

  static boolean asked() {
    return asked("OPENROUTER_API_KEY");
  }

  static Stream<String> models() {
    var usual =
        String.join(
            ",",
            "x-ai/grok-4.7",
            "meta/muse-spark-1.3",
            "mistralai/mistral-large-4-0",
            "nvidia/nemotron-3.5-super-vl",
            "cohere/command-a-plus");
    return Stream.of(model("openrouter", usual).split(","));
  }

  @Override
  String model() {
    return model;
  }

  /** That is up to whoever it asks, which may not be the same twice. */
  @Override
  boolean promisesToRemember() {
    return false;
  }
}
