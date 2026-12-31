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
import org.jwcarman.varve.bedrock.BedrockCacheTtl;
import org.jwcarman.varve.bedrock.BedrockEffort;
import org.jwcarman.varve.bedrock.BedrockProperties;
import org.jwcarman.varve.bedrock.BedrockProvider;

/** Only if the environment says who is asking, and never as whoever happens to be the default. */
@EnabledIf("asked")
class BedrockLiveTest extends LiveChecks {

  static boolean asked() {
    return asked("AWS_BEARER_TOKEN_BEDROCK", "AWS_ACCESS_KEY_ID", "AWS_PROFILE");
  }

  @Override
  BedrockProvider connect() {
    return BedrockProvider.of(config ->
        config
            .fromEnv()
            .property(
                BedrockProperties.CACHE_TTL,
                claude() ? BedrockCacheTtl.FIVE_MINUTES : BedrockCacheTtl.DISABLED)
            .timeout(Duration.ofMinutes(5)));
  }

  @Override
  String model() {
    return model("bedrock", "global.anthropic.claude-sonnet-5-5");
  }

  /** Many of the others turn away a request that says any of what is only said to this one. */
  private boolean claude() {
    return model().contains("claude");
  }

  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return claude() ? options.withProperty(BedrockProperties.EFFORT, BedrockEffort.HIGH) : options;
  }

  @Override
  boolean givesThoughtsBack() {
    return claude();
  }

  @Override
  boolean promisesToRemember() {
    return claude();
  }
}
