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
package org.jwcarman.varve.bedrock;

import io.micrometer.observation.ObservationRegistry;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jwcarman.varve.VendorProperty;
import org.jwcarman.varve.spi.VendorProperties;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.token.credentials.SdkToken;
import software.amazon.awssdk.auth.token.credentials.StaticTokenProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.http.Protocol;
import software.amazon.awssdk.http.ProtocolNegotiation;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;
import software.amazon.awssdk.services.bedrockruntime.auth.scheme.BedrockRuntimeAuthSchemeProvider;

/** What there is to say about one provider that speaks Bedrock's Converse API. */
public final class BedrockProviderConfig {

  /** Amazon's client would give up on a model that is silent for half a minute. */
  private static final Duration USUAL_TIMEOUT = Duration.ofMinutes(10);

  private static final Duration CONNECT = Duration.ofSeconds(5);

  private BedrockRuntimeAsyncClient client;
  private boolean fromEnv;
  private String region;
  private String apiKey;
  private AwsCredentialsProvider credentials;
  private String baseUrl;
  private Duration timeout = USUAL_TIMEOUT;
  private ObservationRegistry observations = ObservationRegistry.NOOP;
  private final Map<String, String> properties = new LinkedHashMap<>();

  BedrockProviderConfig() {}

  /**
   * Uses whatever the SDK finds in the environment, except where this says otherwise. That includes
   * the profiles of whoever runs it.
   */
  public BedrockProviderConfig fromEnv() {
    this.fromEnv = true;
    return this;
  }

  /** Such as {@code us-east-1}. */
  public BedrockProviderConfig region(String region) {
    this.region = region;
    return this;
  }

  /** One of Bedrock's own, in place of credentials. */
  public BedrockProviderConfig apiKey(String apiKey) {
    this.apiKey = apiKey;
    return this;
  }

  public BedrockProviderConfig credentials(AwsCredentialsProvider credentials) {
    this.credentials = credentials;
    return this;
  }

  public BedrockProviderConfig baseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
    return this;
  }

  /** How long a call may take, from beginning to end. */
  public BedrockProviderConfig timeout(Duration timeout) {
    if (!timeout.isPositive()) {
      throw new IllegalArgumentException("not a time anybody can wait: " + timeout);
    }
    this.timeout = timeout;
    return this;
  }

  /**
   * Used instead of all of the above. Whoever made it closes it, and says how often it tries, which
   * is more than once unless they say otherwise.
   */
  public BedrockProviderConfig client(BedrockRuntimeAsyncClient client) {
    this.client = client;
    return this;
  }

  /** Where to report every call, for metrics and traces. Nowhere, unless told otherwise. */
  public BedrockProviderConfig observations(ObservationRegistry registry) {
    this.observations = Objects.requireNonNull(registry, "registry");
    return this;
  }

  /** Holds for every call that does not say otherwise. */
  public <T> BedrockProviderConfig property(VendorProperty<T> property, T value) {
    return property(property.name(), property.format(value));
  }

  /** By name, as in a file. */
  public BedrockProviderConfig property(String name, String value) {
    properties.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, name));
    return this;
  }

  BedrockProvider build() {
    VendorProperties.requireOwn(properties, BedrockProperties.PREFIX);
    BedrockSettings.read(properties);
    boolean ours = client == null;
    var provider =
        new BedrockProvider(
            ours ? newClient() : client, ours, Map.copyOf(properties), observations);
    BedrockSettings.warn(properties);
    return provider;
  }

  private BedrockRuntimeAsyncClient newClient() {
    boolean keyed = apiKey != null && !apiKey.isBlank();
    if (keyed && credentials != null) {
      throw new IllegalStateException("say apiKey(...) or credentials(...), but not both");
    }
    if (!fromEnv && !keyed && credentials == null) {
      throw new IllegalStateException(
          "say apiKey(...), credentials(...), fromEnv() or client(...)");
    }
    if (!fromEnv && region == null) {
      throw new IllegalStateException("say region(...), fromEnv() or client(...)");
    }
    var http =
        NettyNioAsyncHttpClient.builder()
            .connectionTimeout(CONNECT)
            .readTimeout(timeout)
            .writeTimeout(timeout);
    if (baseUrl != null && baseUrl.startsWith("http:")) {
      // Without encryption there is no agreeing on anything newer, and Amazon's client assumes it.
      http.protocol(Protocol.HTTP1_1).protocolNegotiation(ProtocolNegotiation.ASSUME_PROTOCOL);
    }
    var builder =
        BedrockRuntimeAsyncClient.builder()
            .httpClientBuilder(http)
            .overrideConfiguration(it -> {
              it.apiCallTimeout(timeout).retryStrategy(AwsRetryStrategy.doNotRetry());
              if (!fromEnv) {
                // Amazon's client reads the profiles of whoever runs it anyway.
                it.defaultProfileFile(ProfileFile.aggregator().build());
              }
            });
    if (region != null) {
      builder.region(Region.of(region));
    }
    if (baseUrl != null) {
      builder.endpointOverride(URI.create(baseUrl));
    }
    // It has to be told which to use, or it would prefer a key it finds in the environment.
    if (keyed) {
      builder
          .tokenProvider(StaticTokenProvider.create(new Key(apiKey)))
          .authSchemeProvider(
              BedrockRuntimeAuthSchemeProvider.defaultProvider(List.of("httpBearerAuth")));
    } else if (credentials != null) {
      builder
          .credentialsProvider(credentials)
          .authSchemeProvider(BedrockRuntimeAuthSchemeProvider.defaultProvider(List.of("sigv4")));
    }
    return builder.build();
  }

  private record Key(String token) implements SdkToken {

    @Override
    public Optional<Instant> expirationTime() {
      return Optional.empty();
    }

    @Override
    public String toString() {
      return "Key[***]";
    }
  }
}
