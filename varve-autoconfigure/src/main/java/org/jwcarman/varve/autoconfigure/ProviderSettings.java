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
package org.jwcarman.varve.autoconfigure;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What an application says under {@code varve.providers.<id>}. All of it is optional for a preset.
 * Without {@link DefaultValue} Spring would give null for what was not said.
 *
 * @param region where in the world, for {@link Wire#BEDROCK}
 * @param properties the vendor's own, such as {@code anthropic.effort}
 */
record ProviderSettings(
    @DefaultValue Optional<Wire> wire,
    @DefaultValue Optional<String> baseUrl,
    @DefaultValue Optional<String> apiKey,
    @DefaultValue Optional<Boolean> enabled,
    @DefaultValue Optional<String> vendor,
    @DefaultValue Optional<String> region,
    @DefaultValue Optional<Duration> timeout,
    @DefaultValue Optional<Boolean> shapeInInstructions,
    @DefaultValue Map<String, String> properties) {

  static final ProviderSettings NONE =
      new ProviderSettings(
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Map.of());

  /** Nothing is said by an empty value, as when a variable in a file was not set. */
  ProviderSettings {
    baseUrl = baseUrl.filter(it -> !it.isBlank());
    apiKey = apiKey.filter(it -> !it.isBlank());
    vendor = vendor.filter(it -> !it.isBlank());
    region = region.filter(it -> !it.isBlank());
    properties = Map.copyOf(properties);
  }

  boolean off() {
    return !enabled.orElse(true);
  }

  /** Leaves out the key, and what the properties are set to. */
  @Override
  public String toString() {
    return "ProviderSettings[wire=%s, baseUrl=%s, apiKey=%s, enabled=%s, vendor=%s, region=%s, properties=%s]"
        .formatted(
            wire,
            baseUrl,
            apiKey.map(_ -> "***"),
            enabled,
            vendor,
            region,
            new TreeSet<>(properties.keySet()));
  }
}
