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

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.ClientOptions;
import com.openai.core.Timeout;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.spi.VendorProperties;

/**
 * What there is to say about any provider reached with OpenAI's client.
 *
 * @param <C> the configuration itself, so that calls can be chained
 */
public abstract sealed class OpenAiProviderConfig<C extends OpenAiProviderConfig<C>>
    permits OpenAiChatProviderConfig, OpenAiResponsesProviderConfig {

  /** A client, and whether whoever has it should close it. */
  record Connection(OpenAIClient client, boolean ours) implements AutoCloseable {

    /** Where the client really goes, if it is OpenAI's and not one that somebody wrote. */
    Optional<String> url() {
      var options = new AtomicReference<ClientOptions>();
      client.withOptions(it -> options.set(it.build()));
      return Optional.ofNullable(options.get()).map(ClientOptions::baseUrl);
    }

    @Override
    public void close() {
      if (ours) {
        client.close();
      }
    }
  }

  private OpenAIClient client;
  private boolean fromEnv;
  private String apiKey;
  private String baseUrl;
  private String organization;
  private Duration timeout;
  private String vendor = "openai";
  private ObservationRegistry observations = ObservationRegistry.NOOP;
  private final Map<String, String> properties = new LinkedHashMap<>();

  OpenAiProviderConfig() {}

  abstract C self();

  /** Uses whatever the SDK finds in the environment, except where this says otherwise. */
  public C fromEnv() {
    this.fromEnv = true;
    return self();
  }

  public C apiKey(String apiKey) {
    this.apiKey = apiKey;
    return self();
  }

  /** For anybody other than OpenAI: {@code http://localhost:1234/v1}. */
  public C baseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
    return self();
  }

  public C organization(String organization) {
    this.organization = organization;
    return self();
  }

  /** How long a call may take, from beginning to end. */
  public C timeout(Duration timeout) {
    if (!timeout.isPositive()) {
      throw new IllegalArgumentException("not a time anybody can wait: " + timeout);
    }
    this.timeout = timeout;
    return self();
  }

  /** Used instead of all of the above. Whoever made it closes it. */
  public C client(OpenAIClient client) {
    this.client = client;
    return self();
  }

  /** Who is really behind it, if not OpenAI: {@code x_ai}. */
  public C vendor(String vendor) {
    if (vendor.isBlank()) {
      throw new IllegalArgumentException("a vendor is needed");
    }
    this.vendor = vendor;
    return self();
  }

  /** Where to report every call, for metrics and traces. Nowhere, unless told otherwise. */
  public C observations(ObservationRegistry registry) {
    this.observations = Objects.requireNonNull(registry, "registry");
    return self();
  }

  /** Holds for every call that does not say otherwise. */
  public <T> C property(VendorProperty<T> property, T value) {
    return property(property.name(), property.format(value));
  }

  /** By name, as in a file. */
  public C property(String name, String value) {
    properties.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, name));
    return self();
  }

  final ObservationRegistry observations() {
    return observations;
  }

  final String vendor() {
    return vendor;
  }

  final Map<String, String> ownProperties() {
    VendorProperties.requireOwn(properties, OpenAiProperties.PREFIX);
    return Map.copyOf(properties);
  }

  final Connection connect() {
    return client == null
        ? new Connection(newClient(), true)
        : new Connection(client.withOptions(options -> options.maxRetries(0)), false);
  }

  private OpenAIClient newClient() {
    if (!fromEnv && (apiKey == null || apiKey.isBlank())) {
      throw new IllegalStateException("say apiKey(...), fromEnv() or client(...)");
    }
    var builder = OpenAIOkHttpClient.builder();
    if (fromEnv) {
      builder.fromEnv();
    }
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    if (baseUrl != null) {
      builder.baseUrl(baseUrl);
    }
    if (organization != null) {
      builder.organization(organization);
    }
    if (timeout != null) {
      builder.timeout(Timeout.builder().request(timeout).build());
    }
    return builder.maxRetries(0).build();
  }
}
