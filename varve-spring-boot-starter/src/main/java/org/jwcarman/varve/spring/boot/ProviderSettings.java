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
package org.jwcarman.varve.spring.boot;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * What an application says under {@code varve.providers.<id>}. All of it is optional for a preset.
 *
 * @param region where in the world, for {@link Wire#BEDROCK}
 * @param properties the vendor's own, such as {@code anthropic.effort}
 */
record ProviderSettings(
    Optional<Wire> wire,
    Optional<String> baseUrl,
    Optional<String> apiKey,
    Optional<Boolean> enabled,
    Optional<String> vendor,
    Optional<String> region,
    Optional<Duration> timeout,
    Optional<Boolean> stateShapes,
    Map<String, String> properties) {

  static final ProviderSettings NONE =
      new ProviderSettings(null, null, null, null, null, null, null, null, null);

  /** Nothing is said by an empty value, as when a variable in a file was not set. */
  ProviderSettings {
    wire = orEmpty(wire);
    baseUrl = orEmpty(baseUrl).filter(it -> !it.isBlank());
    apiKey = orEmpty(apiKey).filter(it -> !it.isBlank());
    enabled = orEmpty(enabled);
    vendor = orEmpty(vendor).filter(it -> !it.isBlank());
    region = orEmpty(region).filter(it -> !it.isBlank());
    timeout = orEmpty(timeout);
    stateShapes = orEmpty(stateShapes);
    properties = properties == null ? Map.of() : Map.copyOf(properties);
  }

  private static <T> Optional<T> orEmpty(Optional<T> value) {
    return value == null ? Optional.empty() : value;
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
