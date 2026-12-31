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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Works out which providers an application has from what it says about them. */
final class ProviderCatalogue {

  private static final Logger LOG = LoggerFactory.getLogger(ProviderCatalogue.class);
  static final String PREFIX = "varve.providers";

  private ProviderCatalogue() {}

  /**
   * @param properties everything else in the application's configuration, where the keys usually
   *     are
   */
  static List<ResolvedProvider> resolve(
      Map<String, ProviderSettings> settings, Function<String, Optional<String>> properties) {
    List<ResolvedProvider> providers = new ArrayList<>();
    for (Preset preset : Preset.ALL) {
      preset(preset, settings.getOrDefault(preset.id(), ProviderSettings.NONE), properties)
          .ifPresent(providers::add);
    }
    settings.forEach((id, own) -> {
      if (Preset.of(id).isEmpty() && !own.off()) {
        providers.add(custom(id, own));
      }
    });
    return List.copyOf(providers);
  }

  private static Optional<ResolvedProvider> preset(
      Preset preset, ProviderSettings own, Function<String, Optional<String>> properties) {
    if (own.off()) {
      return Optional.empty();
    }
    Optional<String> key = own.apiKey();
    if (preset.keyProperty().isPresent()) {
      String usual = preset.keyProperty().get();
      key = key.or(() -> properties.apply(usual).filter(it -> !it.isBlank()));
      if (key.isEmpty()) {
        if (own.enabled().isPresent()) {
          LOG.warn(
              "{}.{} is enabled but has no key. Set {}, or {}.{}.api-key.",
              PREFIX,
              preset.id(),
              usual,
              PREFIX,
              preset.id());
        }
        return Optional.empty();
      }
    } else if (own.enabled().isEmpty()) {
      return Optional.empty();
    }
    Wire wire = own.wire().orElse(preset.wire());
    boolean asShipped = wire == preset.wire();
    Optional<String> baseUrl =
        own.baseUrl()
            .or(() ->
                "openai".equals(preset.id())
                    ? properties.apply("openai.base-url").filter(it -> !it.isBlank())
                    : Optional.empty())
            .or(preset::baseUrl);
    // What a preset says beyond where it is was measured on the wire it comes with.
    Map<String, String> all = new LinkedHashMap<>(asShipped ? preset.properties() : Map.of());
    all.putAll(own.properties());
    return Optional.of(
        new ResolvedProvider(
            preset.id(),
            wire,
            baseUrl,
            own.vendor().orElse(preset.vendor()),
            own.region(),
            key,
            own.timeout(),
            own.shapeInInstructions().orElse(asShipped && preset.shapeInInstructions()),
            all));
  }

  private static ResolvedProvider custom(String id, ProviderSettings own) {
    Wire wire = own.wire().orElseThrow(() -> missing(id, "wire", ""));
    if (wire == Wire.BEDROCK) {
      // It is where its region is, and Amazon's client can find out who asks.
      own.region().orElseThrow(() -> missing(id, "region", ""));
    } else {
      own.baseUrl().orElseThrow(() -> missing(id, "base-url", ""));
      own.apiKey()
          .orElseThrow(() -> missing(id, "api-key", " If it asks for none, any word will do."));
    }
    return new ResolvedProvider(
        id,
        wire,
        own.baseUrl(),
        own.vendor().orElse(wire.vendor()),
        own.region(),
        own.apiKey(),
        own.timeout(),
        own.shapeInInstructions().orElse(false),
        own.properties());
  }

  private static IllegalStateException missing(String id, String what, String hint) {
    return new IllegalStateException(
        "%s.%s.%s is needed, as %s is not a preset.%s".formatted(PREFIX, id, what, id, hint));
  }
}
