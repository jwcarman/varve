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

import org.junit.jupiter.api.condition.EnabledIf;

@EnabledIf("asked")
class MistralLiveTest extends PresetLiveChecks {

  MistralLiveTest() {
    super("mistral", "MISTRAL_API_KEY");
  }

  static boolean asked() {
    return asked("MISTRAL_API_KEY");
  }

  @Override
  String model() {
    return model("mistral", "mistral-large-4-0");
  }

  /** It promises to only with a key, which Varve has no way to send. It has done so without. */
  @Override
  boolean promisesToRemember() {
    return false;
  }
}
