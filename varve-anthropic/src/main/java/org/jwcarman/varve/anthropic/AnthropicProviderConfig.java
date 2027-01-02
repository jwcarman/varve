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

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.Timeout;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.spi.VendorProperties;

/** What there is to say about one provider that speaks Anthropic's Messages API. */
public final class AnthropicProviderConfig {

  private final Surroundings surroundings;
  private AnthropicClient client;
  private boolean fromEnv;
  private String apiKey;
  private String baseUrl;
  private Duration timeout;
  private ObservationRegistry observations = ObservationRegistry.NOOP;
  private final Map<String, String> properties = new LinkedHashMap<>();

  AnthropicProviderConfig() {
    this(Surroundings.REAL);
  }

  AnthropicProviderConfig(Surroundings surroundings) {
    this.surroundings = surroundings;
  }

  /** Uses whatever the SDK finds in the environment, except where this says otherwise. */
  public AnthropicProviderConfig fromEnv() {
    this.fromEnv = true;
    return this;
  }

  public AnthropicProviderConfig apiKey(String apiKey) {
    this.apiKey = apiKey;
    return this;
  }

  public AnthropicProviderConfig baseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
    return this;
  }

  /** How long a call may take, from beginning to end. */
  public AnthropicProviderConfig timeout(Duration timeout) {
    if (!timeout.isPositive()) {
      throw new IllegalArgumentException("not a time anybody can wait: " + timeout);
    }
    this.timeout = timeout;
    return this;
  }

  /** Used instead of all of the above. Whoever made it closes it. */
  public AnthropicProviderConfig client(AnthropicClient client) {
    this.client = client;
    return this;
  }

  /** Where to report every call, for metrics and traces. Nowhere, unless told otherwise. */
  public AnthropicProviderConfig observations(ObservationRegistry registry) {
    this.observations = Objects.requireNonNull(registry, "registry");
    return this;
  }

  /** Holds for every call that does not say otherwise. */
  public <T> AnthropicProviderConfig property(VendorProperty<T> property, T value) {
    return property(property.name(), property.format(value));
  }

  /** By name, as in a file. */
  public AnthropicProviderConfig property(String name, String value) {
    properties.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, name));
    return this;
  }

  AnthropicProvider build() {
    VendorProperties.requireOwn(properties, AnthropicProperties.PREFIX);
    AnthropicSettings.read(properties);
    boolean ours = client == null;
    var provider =
        new AnthropicProvider(
            ours ? newClient() : client.withOptions(options -> options.maxRetries(0)),
            ours,
            Map.copyOf(properties),
            observations);
    AnthropicSettings.warn(properties);
    return provider;
  }

  private AnthropicClient newClient() {
    boolean keyed = apiKey != null && !apiKey.isBlank();
    if (!fromEnv && !keyed) {
      throw new IllegalStateException("say apiKey(...), fromEnv() or client(...)");
    }
    if (!keyed && !surroundings.mayHaveCredentials()) {
      throw new IllegalStateException(
          "there are no credentials for Anthropic: set ANTHROPIC_API_KEY or ANTHROPIC_AUTH_TOKEN,"
              + " sign in with a profile, or say apiKey(...) or client(...)");
    }
    var builder = AnthropicOkHttpClient.builder();
    if (fromEnv) {
      builder.fromEnv();
    }
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    if (baseUrl != null) {
      builder.baseUrl(baseUrl);
    }
    if (timeout != null) {
      builder.timeout(Timeout.builder().request(timeout).build());
    }
    return builder.maxRetries(0).build();
  }
}
