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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.InferenceProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ClassUtils;

/** Makes a bean of each provider, named by its id, beside any that the application makes itself. */
final class ProviderRegistrar implements BeanDefinitionRegistryPostProcessor {

  private static final Logger LOG = LoggerFactory.getLogger(ProviderRegistrar.class);

  private final Environment environment;
  private final ResourceLoader resources;

  ProviderRegistrar(Environment environment, ResourceLoader resources) {
    this.environment = environment;
    this.resources = resources;
  }

  @Override
  public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
    var settings =
        Binder.get(environment)
            .bind(ProviderCatalogue.PREFIX, Bindable.mapOf(String.class, ProviderSettings.class))
            .orElse(Map.of());
    List<ResolvedProvider> registered = new ArrayList<>();
    for (ResolvedProvider provider :
        ProviderCatalogue.resolve(
            settings, name -> Optional.ofNullable(environment.getProperty(name)))) {
      if (!ClassUtils.isPresent(provider.wire().adapter(), resources.getClassLoader())) {
        LOG.warn("{} is left out, as {} is missing", provider, provider.wire().module());
        continue;
      }
      if (registry.containsBeanDefinition(provider.id())) {
        throw new IllegalStateException(
            "there is a bean called %1$s, and also a provider. Rename the bean, or set %2$s.%1$s.enabled=false."
                .formatted(provider.id(), ProviderCatalogue.PREFIX));
      }
      registry.registerBeanDefinition(provider.id(), definition(provider));
      registered.add(provider);
    }
    LOG.info("Varve's providers: {}", registered);
  }

  private static RootBeanDefinition definition(ResolvedProvider provider) {
    var definition =
        new RootBeanDefinition(InferenceProvider.class, () -> WireProviders.build(provider));
    definition.setDestroyMethodName(AbstractBeanDefinition.INFER_METHOD);
    return definition;
  }

  @Override
  public void postProcessBeanFactory(ConfigurableListableBeanFactory beans) {
    // Everything is registered by now.
  }
}
