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
package org.jwcarman.varve.gemini;

import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.VendorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The properties, once read. */
record GeminiSettings(
    Optional<GeminiThinkingLevel> thinkingLevel,
    Optional<GeminiThinkingSummaries> thinkingSummaries,
    Optional<GeminiServiceTier> serviceTier) {

  private static final Logger LOG = LoggerFactory.getLogger(GeminiSettings.class);

  static GeminiSettings read(Map<String, String> properties) {
    return new GeminiSettings(
        GeminiProperties.THINKING_LEVEL.in(properties),
        GeminiProperties.THINKING_SUMMARIES.in(properties),
        GeminiProperties.SERVICE_TIER.in(properties));
  }

  /** For one call. */
  static GeminiSettings read(Map<String, String> provider, InferenceOptions options) {
    return read(VendorProperties.merged(provider, options));
  }

  /** Before the call, what metrics and traces are told of it. */
  InferenceObservation observation(InferenceOptions options) {
    var seen = new InferenceObservation(GeminiProvider.VENDOR, options);
    thinkingLevel.ifPresent(it -> seen.reasoningLevel(GeminiRequests.sent(it)));
    serviceTier.ifPresent(it -> seen.requestedServiceTier(GeminiRequests.sent(it)));
    return seen;
  }

  /** The only place that warns, so that a call never does. */
  static void warn(Map<String, String> properties) {
    VendorProperties.unsupported(properties, GeminiProperties.PREFIX, GeminiProperties.SUPPORTED)
        .forEach(name ->
            LOG.warn(
                "{} is ignored, since gemini does not support it. It does support {}",
                name,
                GeminiProperties.SUPPORTED.stream().map(VendorProperty::name).toList()));
  }
}
