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
package org.jwcarman.varve.gemini;

import com.google.genai.Client;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import okhttp3.OkHttpClient;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.spi.VendorProperties;

/** What there is to say about one provider that speaks Gemini's API. */
public final class GeminiProviderConfig {

  private static final String USUAL_BASE_URL = "https://generativelanguage.googleapis.com";

  /** Google's client would wait forever. */
  private static final Duration USUAL_TIMEOUT = Duration.ofMinutes(10);

  private Client client;
  private boolean fromEnv;
  private String apiKey;
  private String baseUrl;
  private Duration timeout = USUAL_TIMEOUT;
  private ObservationRegistry observations = ObservationRegistry.NOOP;
  private final Map<String, String> properties = new LinkedHashMap<>();

  GeminiProviderConfig() {}

  /** Uses whatever the SDK finds in the environment, except where this says otherwise. */
  public GeminiProviderConfig fromEnv() {
    this.fromEnv = true;
    return this;
  }

  public GeminiProviderConfig apiKey(String apiKey) {
    this.apiKey = apiKey;
    return this;
  }

  public GeminiProviderConfig baseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
    return this;
  }

  /** How long a call may take, from beginning to end. */
  public GeminiProviderConfig timeout(Duration timeout) {
    if (!timeout.isPositive()) {
      throw new IllegalArgumentException("not a time anybody can wait: " + timeout);
    }
    this.timeout = timeout;
    return this;
  }

  /**
   * Used instead of all of the above. Whoever made it closes it, and says how often it tries, which
   * is five times unless they say otherwise.
   */
  public GeminiProviderConfig client(Client client) {
    this.client = client;
    return this;
  }

  /** Where to report every call, for metrics and traces. Nowhere, unless told otherwise. */
  public GeminiProviderConfig observations(ObservationRegistry registry) {
    this.observations = Objects.requireNonNull(registry, "registry");
    return this;
  }

  /** Holds for every call that does not say otherwise. */
  public <T> GeminiProviderConfig property(VendorProperty<T> property, T value) {
    return property(property.name(), property.format(value));
  }

  /** By name, as in a file. */
  public GeminiProviderConfig property(String name, String value) {
    properties.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, name));
    return this;
  }

  GeminiProvider build() {
    VendorProperties.requireOwn(properties, GeminiProperties.PREFIX);
    GeminiSettings.read(properties);
    boolean ours = client == null;
    var provider =
        new GeminiProvider(
            ours ? newClient() : client, ours, Map.copyOf(properties), observations, url());
    GeminiSettings.warn(properties);
    return provider;
  }

  private Client newClient() {
    if (!fromEnv && (apiKey == null || apiKey.isBlank())) {
      throw new IllegalStateException("say apiKey(...), fromEnv() or client(...)");
    }
    var builder = Client.builder().clientOptions(patient());
    if (!fromEnv) {
      // Google's client looks there anyway, and may even call another service because of it.
      builder.vertexAI(false);
    }
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    // Its own client would try five times.
    var http = HttpOptions.builder().retryOptions(HttpRetryOptions.builder().attempts(1).build());
    if (baseUrl != null || !fromEnv) {
      http.baseUrl(baseUrl == null ? USUAL_BASE_URL : baseUrl);
    }
    builder.httpOptions(http.build());
    return builder.build();
  }

  /** Nothing, if only Google's client knows, since it will not say. */
  private Optional<String> url() {
    if (client != null) {
      return Optional.empty();
    }
    return Optional.ofNullable(baseUrl == null && !fromEnv ? USUAL_BASE_URL : baseUrl);
  }

  /** Google's own timeout only limits how long it may be silent. */
  private ClientOptions patient() {
    return ClientOptions.builder()
        .customHttpClient(
            new OkHttpClient.Builder()
                .callTimeout(timeout)
                .connectTimeout(Duration.ZERO)
                .readTimeout(Duration.ZERO)
                .writeTimeout(Duration.ZERO)
                .build())
        .build();
  }
}
