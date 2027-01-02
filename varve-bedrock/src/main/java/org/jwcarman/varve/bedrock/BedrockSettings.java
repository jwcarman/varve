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
package org.jwcarman.varve.bedrock;

import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.VendorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The properties, once read. */
record BedrockSettings(
    Optional<Float> temperature,
    Optional<Float> topP,
    Optional<BedrockEffort> effort,
    Optional<BedrockThinkingType> thinking,
    BedrockCacheTtl cacheTtl,
    Optional<BedrockServiceTier> serviceTier) {

  private static final Logger LOG = LoggerFactory.getLogger(BedrockSettings.class);

  static BedrockSettings read(Map<String, String> properties) {
    return new BedrockSettings(
        BedrockProperties.TEMPERATURE.in(properties),
        BedrockProperties.TOP_P.in(properties),
        BedrockProperties.EFFORT.in(properties),
        BedrockProperties.THINKING_TYPE.in(properties),
        BedrockProperties.CACHE_TTL.in(properties).orElse(BedrockCacheTtl.DISABLED),
        BedrockProperties.SERVICE_TIER.in(properties));
  }

  /** For one call. */
  static BedrockSettings read(Map<String, String> provider, InferenceOptions options) {
    return read(VendorProperties.merged(provider, options));
  }

  boolean remembersThoughts() {
    return thinking.filter(BedrockThinkingType.DISABLED::equals).isEmpty();
  }

  /** Before the call, what metrics and traces are told of it. */
  InferenceObservation observation(InferenceOptions options) {
    var seen = new InferenceObservation(BedrockProvider.VENDOR, options);
    // By way of its text, or 0.7 would be told as 0.699999988079071.
    temperature.ifPresent(it -> seen.temperature(Double.parseDouble(it.toString())));
    topP.ifPresent(it -> seen.topP(Double.parseDouble(it.toString())));
    effort.ifPresent(it -> seen.reasoningLevel(ConverseRequests.sent(it)));
    serviceTier.ifPresent(it -> seen.requestedServiceTier(ConverseRequests.sent(it)));
    return seen;
  }

  /** The only place that warns, so that a call never does. */
  static void warn(Map<String, String> properties) {
    VendorProperties.unsupported(properties, BedrockProperties.PREFIX, BedrockProperties.SUPPORTED)
        .forEach(name ->
            LOG.warn(
                "{} is ignored, since bedrock does not support it. It does support {}",
                name,
                BedrockProperties.SUPPORTED.stream().map(VendorProperty::name).toList()));
  }
}
