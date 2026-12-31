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
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.bedrock.BedrockCacheTtl;
import org.jwcarman.varve.bedrock.BedrockEffort;
import org.jwcarman.varve.bedrock.BedrockProperties;
import org.jwcarman.varve.bedrock.BedrockProvider;
import org.jwcarman.varve.bedrock.BedrockThinkingType;

/** Only if the environment says who is asking, and never as whoever happens to be the default. */
@EnabledIf("asked")
@ParameterizedClass
@MethodSource("models")
class BedrockLiveTest extends LiveChecks {

  private final String model;

  BedrockLiveTest(String model) {
    this.model = model;
  }

  /** Every account may use these. For Claude, somebody has to have filled in a form. */
  static Stream<String> models() {
    var usual =
        String.join(
            ",",
            "global.amazon.ergo-1.0",
            "mistral.mistral-large-3-675b-instruct",
            "nvidia.nemotron-super-3-120b",
            "openai.gpt-oss-120b-1:0");
    return Stream.of(model("bedrock", usual).split(","));
  }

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
    return model;
  }

  /** Many of the others turn away a request that says any of what is only said to this one. */
  private boolean claude() {
    return model().contains("claude");
  }

  /** The last one that can only be told how many tokens to think with, which Varve does not do. */
  private boolean thinksAsItSeesFit() {
    return claude() && !model().contains("haiku-4-5");
  }

  @Override
  InferenceOptions thinking(InferenceOptions options) {
    // The older ones do not think unless they are told to.
    return thinksAsItSeesFit()
        ? options
            .withProperty(BedrockProperties.THINKING_TYPE, BedrockThinkingType.ADAPTIVE)
            .withProperty(BedrockProperties.EFFORT, BedrockEffort.HIGH)
        : options;
  }

  @Override
  boolean givesThoughtsBack() {
    return thinksAsItSeesFit();
  }

  @Override
  boolean promisesToRemember() {
    return claude();
  }
}
