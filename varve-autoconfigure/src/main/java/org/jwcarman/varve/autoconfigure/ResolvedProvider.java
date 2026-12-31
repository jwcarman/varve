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

/**
 * One provider, with everything about it decided.
 *
 * @param apiKey empty if it asks for none, or if Amazon's client is to find out who asks
 */
record ResolvedProvider(
    String id,
    Wire wire,
    Optional<String> baseUrl,
    String vendor,
    Optional<String> region,
    Optional<String> apiKey,
    Optional<Duration> timeout,
    boolean shapeInInstructions,
    Map<String, String> properties) {

  /** For a log, so without the key, and without what the properties are set to. */
  @Override
  public String toString() {
    return "%s (%s, %s%s, vendor %s%s)"
        .formatted(
            id,
            wire,
            baseUrl.orElse("the vendor's own endpoint"),
            region.map(it -> " in " + it).orElse(""),
            vendor,
            properties.isEmpty() ? "" : ", " + new TreeSet<>(properties.keySet()));
  }
}
