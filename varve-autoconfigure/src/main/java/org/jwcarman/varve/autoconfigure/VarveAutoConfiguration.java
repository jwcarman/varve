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

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;

/**
 * Makes an {@code InferenceProvider} of each entry under {@code varve.providers}, and of each
 * service it knows whose key is there. Ask for one by name, or for a {@code Map} of them all.
 */
@AutoConfiguration
public class VarveAutoConfiguration {

  VarveAutoConfiguration() {}

  @Bean
  static ProviderRegistrar varveProviderRegistrar(
      Environment environment,
      ResourceLoader resources,
      ObjectProvider<ObservationRegistry> observations) {
    return new ProviderRegistrar(environment, resources, observations);
  }
}
