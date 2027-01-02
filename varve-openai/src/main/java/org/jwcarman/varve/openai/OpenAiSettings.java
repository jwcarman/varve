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
package org.jwcarman.varve.openai;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.VendorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The properties, once read. What one way of asking cannot do is refused, not left out. */
record OpenAiSettings(
    Optional<OpenAiReasoningEffort> effort,
    Optional<OpenAiReasoningSummary> summary,
    boolean strictTools,
    Optional<OpenAiServiceTier> serviceTier) {

  private static final Logger LOG = LoggerFactory.getLogger(OpenAiSettings.class);

  static OpenAiSettings chat(Map<String, String> properties) {
    var settings = read(properties);
    if (settings.summary().isPresent()) {
      throw onlyResponses(OpenAiProperties.REASONING_SUMMARY.name());
    }
    if (settings.serviceTier().filter(OpenAiServiceTier.ULTRAFAST::equals).isPresent()) {
      throw onlyResponses(OpenAiProperties.SERVICE_TIER.name() + " ULTRAFAST");
    }
    return settings;
  }

  static OpenAiSettings responses(Map<String, String> properties) {
    if (OpenAiProperties.TOOLS_STRICT.in(properties).filter(strict -> !strict).isPresent()) {
      throw new IllegalArgumentException(
          OpenAiProperties.TOOLS_STRICT.name()
              + " cannot be false for the Responses API, which is always asked to be strict");
    }
    return read(properties);
  }

  private static OpenAiSettings read(Map<String, String> properties) {
    return new OpenAiSettings(
        OpenAiProperties.REASONING_EFFORT.in(properties),
        OpenAiProperties.REASONING_SUMMARY.in(properties),
        OpenAiProperties.TOOLS_STRICT.in(properties).orElse(false),
        OpenAiProperties.SERVICE_TIER.in(properties));
  }

  private static IllegalArgumentException onlyResponses(String what) {
    return new IllegalArgumentException(
        what + " is not for chat completions, only for the Responses API");
  }

  /** The only place that warns, so that a call never does. */
  static void check(
      Map<String, String> properties,
      Function<Map<String, String>, OpenAiSettings> reader,
      String vendor) {
    reader.apply(properties);
    VendorProperties.unsupported(properties, OpenAiProperties.PREFIX, OpenAiProperties.SUPPORTED)
        .forEach(name ->
            LOG.warn(
                "{} is ignored, since {} does not support it. It does support {}",
                name,
                vendor,
                OpenAiProperties.SUPPORTED.stream().map(VendorProperty::name).toList()));
  }

  /** Before the call, what metrics and traces are told of it. */
  InferenceObservation observation(String vendor, InferenceOptions options, String api) {
    var seen = new InferenceObservation(vendor, options).vendorAttribute("openai.api.type", api);
    effort.ifPresent(it -> seen.reasoningLevel(sent(it)));
    serviceTier.ifPresent(it -> seen.requestedServiceTier(sent(it)));
    return seen;
  }

  /** As OpenAI spells it. */
  static String sent(Enum<?> value) {
    return value.name().toLowerCase(Locale.ROOT);
  }
}
