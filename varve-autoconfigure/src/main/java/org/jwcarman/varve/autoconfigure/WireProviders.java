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
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.anthropic.AnthropicProvider;
import org.jwcarman.varve.bedrock.BedrockProvider;
import org.jwcarman.varve.gemini.GeminiProvider;
import org.jwcarman.varve.openai.OpenAiChatProvider;
import org.jwcarman.varve.openai.OpenAiProviderConfig;
import org.jwcarman.varve.openai.OpenAiResponsesProvider;

/**
 * Builds a provider for each wire. Each is in a class of its own, so that nothing is loaded that an
 * application does not have.
 */
final class WireProviders {

  /** Servers on this computer ask for no key, but the clients insist on one. */
  private static final String NO_KEY = "none";

  private WireProviders() {}

  static InferenceProvider build(ResolvedProvider provider, ObservationRegistry registry) {
    if (provider.shapeInInstructions() && provider.wire() != Wire.OPENAI_CHAT) {
      throw new IllegalStateException(
          "%s.%s.shape-in-instructions is only for %s, not %s"
              .formatted(
                  ProviderCatalogue.PREFIX, provider.id(), Wire.OPENAI_CHAT, provider.wire()));
    }
    if (provider.region().isPresent() && provider.wire() != Wire.BEDROCK) {
      throw new IllegalStateException(
          "%s.%s.region is only for %s, not %s"
              .formatted(ProviderCatalogue.PREFIX, provider.id(), Wire.BEDROCK, provider.wire()));
    }
    return switch (provider.wire()) {
      case OPENAI_CHAT -> OpenAi.chat(provider, registry);
      case OPENAI_RESPONSES -> OpenAi.responses(provider, registry);
      case ANTHROPIC -> Anthropic.messages(provider, registry);
      case GEMINI -> Gemini.interactions(provider, registry);
      case BEDROCK -> Bedrock.converse(provider, registry);
    };
  }

  private static final class OpenAi {

    static InferenceProvider chat(ResolvedProvider provider, ObservationRegistry registry) {
      return OpenAiChatProvider.of(it -> {
        configure(it, provider, registry);
        if (provider.shapeInInstructions()) {
          it.shapeInInstructions();
        }
      });
    }

    static InferenceProvider responses(ResolvedProvider provider, ObservationRegistry registry) {
      return OpenAiResponsesProvider.of(it -> configure(it, provider, registry));
    }

    private static void configure(
        OpenAiProviderConfig<?> config, ResolvedProvider provider, ObservationRegistry registry) {
      config.apiKey(provider.apiKey().orElse(NO_KEY)).vendor(provider.vendor());
      provider.baseUrl().ifPresent(config::baseUrl);
      provider.timeout().ifPresent(config::timeout);
      provider.properties().forEach(config::property);
      config.observations(registry);
    }
  }

  private static final class Anthropic {

    static InferenceProvider messages(ResolvedProvider provider, ObservationRegistry registry) {
      return AnthropicProvider.of(it -> {
        it.apiKey(provider.apiKey().orElse(NO_KEY));
        provider.baseUrl().ifPresent(it::baseUrl);
        provider.timeout().ifPresent(it::timeout);
        provider.properties().forEach(it::property);
        it.observations(registry);
      });
    }
  }

  private static final class Gemini {

    static InferenceProvider interactions(ResolvedProvider provider, ObservationRegistry registry) {
      return GeminiProvider.of(it -> {
        it.apiKey(provider.apiKey().orElse(NO_KEY));
        provider.baseUrl().ifPresent(it::baseUrl);
        provider.timeout().ifPresent(it::timeout);
        provider.properties().forEach(it::property);
        it.observations(registry);
      });
    }
  }

  private static final class Bedrock {

    /** Whatever was not said, Amazon's client looks for. */
    static InferenceProvider converse(ResolvedProvider provider, ObservationRegistry registry) {
      return BedrockProvider.of(it -> {
        if (provider.region().isEmpty() || provider.apiKey().isEmpty()) {
          it.fromEnv();
        }
        provider.region().ifPresent(it::region);
        provider.apiKey().ifPresent(it::apiKey);
        provider.baseUrl().ifPresent(it::baseUrl);
        provider.timeout().ifPresent(it::timeout);
        provider.properties().forEach(it::property);
        it.observations(registry);
      });
    }
  }
}
