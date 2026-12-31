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

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A service that needs no more than a key, or no more than to be turned on if it runs on this
 * computer or finds out by itself who asks.
 *
 * @param keyProperty where its key usually is
 * @param shapeInInstructions whether its models have to be told the shape of an answer when there
 *     are tools, as its server cannot do both, or some of its models then make up an answer
 */
record Preset(
    String id,
    Wire wire,
    Optional<String> baseUrl,
    String vendor,
    Optional<String> keyProperty,
    boolean shapeInInstructions,
    Map<String, String> properties) {

  /** Each hosted one that has this was measured to accept it. */
  private static final Map<String, String> STRICT_TOOLS = Map.of("openai.tools.strict", "true");

  static final List<Preset> ALL =
      List.of(
          // On its Chat Completions, its models may not reason and call tools.
          new Preset(
              "openai",
              Wire.OPENAI_RESPONSES,
              Optional.empty(),
              "openai",
              Optional.of("openai.api-key"),
              false,
              Map.of()),
          new Preset(
              "anthropic",
              Wire.ANTHROPIC,
              Optional.empty(),
              "anthropic",
              Optional.of("anthropic.api-key"),
              false,
              Map.of()),
          new Preset(
              "gemini",
              Wire.GEMINI,
              Optional.empty(),
              "gcp.gemini",
              Optional.of("gemini.api-key"),
              false,
              Map.of()),
          // Has to be turned on, as credentials for something else may be lying around.
          new Preset(
              "bedrock",
              Wire.BEDROCK,
              Optional.empty(),
              "aws.bedrock",
              Optional.empty(),
              false,
              Map.of()),
          likeOpenAi("xai", "https://api.x.ai/v1", "x_ai", false),
          likeOpenAi("openrouter", "https://openrouter.ai/api/v1", "openrouter", true),
          likeOpenAi("nvidia", "https://integrate.api.nvidia.com/v1", "nvidia", true),
          likeOpenAi("groq", "https://api.groq.com/openai/v1", "groq", true),
          likeOpenAi("mistral", "https://api.mistral.ai/v1", "mistral_ai", true),
          // Turns away tools of which only some are strict, and not every tool can be.
          new Preset(
              "cerebras",
              Wire.OPENAI_CHAT,
              Optional.of("https://api.cerebras.ai/v1"),
              "cerebras",
              Optional.of("cerebras.api-key"),
              true,
              Map.of()),
          onThisComputer("lmstudio", "http://localhost:1234/v1"),
          onThisComputer("ollama", "http://localhost:11434/v1"));

  private static Preset likeOpenAi(
      String id, String baseUrl, String vendor, boolean shapeInInstructions) {
    return new Preset(
        id,
        Wire.OPENAI_CHAT,
        Optional.of(baseUrl),
        vendor,
        Optional.of(id + ".api-key"),
        shapeInInstructions,
        STRICT_TOOLS);
  }

  /** Told the shape, or it would make up an answer instead of calling a tool. */
  private static Preset onThisComputer(String id, String baseUrl) {
    return new Preset(
        id, Wire.OPENAI_CHAT, Optional.of(baseUrl), id, Optional.empty(), true, Map.of());
  }

  static Optional<Preset> of(String id) {
    return ALL.stream().filter(it -> it.id().equals(id)).findFirst();
  }
}
