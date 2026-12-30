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

import java.util.HashMap;
import java.util.Map;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.autoconfigure.VarveAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** A host that speaks Chat Completions, set up the way a Spring Boot application gets it. */
abstract class PresetLiveChecks extends LiveChecks {

  private final String id;
  private final String key;

  /**
   * @param id the preset
   * @param key the variable that holds its key
   */
  PresetLiveChecks(String id, String key) {
    this.id = id;
    this.key = key;
  }

  /** Whatever the preset does not say already, by its name under the provider. */
  Map<String, Object> settings() {
    return Map.of();
  }

  /** Nothing in the context has to be closed but the provider, which is. */
  @Override
  InferenceProvider connect() {
    var prefix = "varve.providers." + id + ".";
    Map<String, Object> properties = new HashMap<>();
    properties.put(id + ".api-key", System.getenv(key));
    properties.put(prefix + "timeout", "5m");
    settings().forEach((name, value) -> properties.put(prefix + name, value));
    var context = new AnnotationConfigApplicationContext();
    context
        .getEnvironment()
        .getPropertySources()
        .addFirst(new MapPropertySource("live", properties));
    context.register(VarveAutoConfiguration.class);
    context.refresh();
    return context.getBean(id, InferenceProvider.class);
  }

  /** Each model decides by itself. */
  @Override
  InferenceOptions thinking(InferenceOptions options) {
    return options;
  }

  /** Chat Completions never says what the model thought. */
  @Override
  boolean givesThoughtsBack() {
    return false;
  }
}
