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
import org.junit.jupiter.api.condition.EnabledIf;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.openai.OpenAiChatProvider;
import org.jwcarman.varve.openai.OpenAiProperties;
import org.jwcarman.varve.openai.OpenAiReasoningEffort;

/** OpenAI only lets a model call tools this way if it does not reason, which not all can stop. */
@EnabledIf("asked")
class OpenAiChatLiveTest extends LiveChecks {

  static boolean asked() {
    return asked("OPENAI_API_KEY");
  }

  @Override
  OpenAiChatProvider connect() {
    return OpenAiChatProvider.of(config ->
        config
            .fromEnv()
            .property(OpenAiProperties.REASONING_EFFORT, OpenAiReasoningEffort.NONE)
            .timeout(Duration.ofMinutes(5)));
  }

  @Override
  String model() {
    return model("openai-chat", "gpt-6.1-terra");
  }

  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return options;
  }

  @Override
  @Test
  @Disabled("it may not reason and call tools")
  void goes_on_thinking_after_a_tool() {
    super.goes_on_thinking_after_a_tool();
  }
}
