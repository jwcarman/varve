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
package org.jwcarman.varve.spi;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.VendorProperty;

/** For whoever implements a provider: what every one of them does with properties. */
public final class VendorProperties {

  private VendorProperties() {}

  /** The provider's own, except where the call says otherwise. */
  public static Map<String, String> merged(Map<String, String> provider, InferenceOptions options) {
    Map<String, String> merged = new LinkedHashMap<>(provider);
    merged.putAll(options.properties());
    return Collections.unmodifiableMap(merged);
  }

  /** Names that are under this prefix, but that nobody knows the meaning of. */
  public static List<String> unsupported(
      Map<String, String> properties, String prefix, Collection<VendorProperty<?>> supported) {
    return properties.keySet().stream()
        .filter(name -> name.startsWith(prefix))
        .filter(name -> supported.stream().noneMatch(it -> it.name().equals(name)))
        .toList();
  }

  /** A provider has no use for another's settings, so finding one there is a mistake. */
  public static void requireOwn(Map<String, String> properties, String prefix) {
    properties.keySet().stream()
        .filter(name -> !name.startsWith(prefix))
        .findFirst()
        .ifPresent(name -> {
          throw new IllegalArgumentException(
              name + " is not for this provider, which only reads " + prefix);
        });
  }
}
