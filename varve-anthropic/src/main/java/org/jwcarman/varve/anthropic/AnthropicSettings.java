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
package org.jwcarman.varve.anthropic;

import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.VendorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The properties, once read. */
record AnthropicSettings(
    Optional<AnthropicThinkingType> thinking,
    int budget,
    AnthropicCacheTtl cacheTtl,
    Optional<AnthropicEffort> effort,
    Optional<AnthropicServiceTier> serviceTier) {

  private static final Logger LOG = LoggerFactory.getLogger(AnthropicSettings.class);

  /** The least Anthropic allows. */
  private static final int LEAST_BUDGET = 1024;

  /** Anthropic has to be told a limit. This is as much as it can write before a call times out. */
  private static final int USUAL_MOST = 16_000;

  static AnthropicSettings read(Map<String, String> properties) {
    var budget = AnthropicProperties.THINKING_BUDGET.in(properties);
    if (budget.filter(it -> it < LEAST_BUDGET).isPresent()) {
      throw new IllegalArgumentException(
          AnthropicProperties.THINKING_BUDGET.name() + " must be at least " + LEAST_BUDGET);
    }
    return new AnthropicSettings(
        AnthropicProperties.THINKING_TYPE
            .in(properties)
            .or(() -> budget.map(_ -> AnthropicThinkingType.ENABLED)),
        budget.orElse(LEAST_BUDGET),
        AnthropicProperties.CACHE_TTL.in(properties).orElse(AnthropicCacheTtl.FIVE_MINUTES),
        AnthropicProperties.EFFORT.in(properties),
        AnthropicProperties.SERVICE_TIER.in(properties));
  }

  /** For one call. */
  static AnthropicSettings read(Map<String, String> provider, InferenceOptions options) {
    var settings = read(VendorProperties.merged(provider, options));
    int most = most(options);
    if (settings.is(AnthropicThinkingType.ENABLED) && most <= settings.budget()) {
      throw new IllegalArgumentException(
          "thinking may use %d tokens, which leaves nothing of %d for an answer"
              .formatted(settings.budget(), most));
    }
    return settings;
  }

  static int most(InferenceOptions options) {
    return options.maxOutputTokens().orElse(USUAL_MOST);
  }

  /** Before the call, what metrics and traces are told of it. */
  InferenceObservation observation(InferenceOptions options) {
    var seen = new InferenceObservation(AnthropicProvider.VENDOR, options).maxTokens(most(options));
    effort.ifPresent(it -> seen.reasoningLevel(MessagesRequests.sent(it)));
    serviceTier.ifPresent(it -> seen.requestedServiceTier(MessagesRequests.sent(it)));
    return seen;
  }

  boolean is(AnthropicThinkingType type) {
    return thinking.filter(type::equals).isPresent();
  }

  /** Anthropic wants thoughts back, except from a model that is told not to have any. */
  boolean remembersThoughts() {
    return !is(AnthropicThinkingType.DISABLED) && !is(AnthropicThinkingType.BETWEEN_TOOLS);
  }

  /** The only place that warns, so that a call never does. */
  static void warn(Map<String, String> properties) {
    VendorProperties.unsupported(
            properties, AnthropicProperties.PREFIX, AnthropicProperties.SUPPORTED)
        .forEach(name ->
            LOG.warn(
                "{} is ignored, since anthropic does not support it. It does support {}",
                name,
                AnthropicProperties.SUPPORTED.stream().map(VendorProperty::name).toList()));
  }
}
