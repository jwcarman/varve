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

import java.util.Locale;

/** The shape of an API, named for whoever designed it. Others may speak it too. */
enum Wire {
  OPENAI_CHAT("openai", "org.jwcarman.varve.openai.OpenAiChatProvider", "varve-openai"),
  OPENAI_RESPONSES("openai", "org.jwcarman.varve.openai.OpenAiResponsesProvider", "varve-openai"),
  ANTHROPIC("anthropic", "org.jwcarman.varve.anthropic.AnthropicProvider", "varve-anthropic"),
  GEMINI("gcp.gemini", "org.jwcarman.varve.gemini.GeminiProvider", "varve-gemini"),
  BEDROCK("aws.bedrock", "org.jwcarman.varve.bedrock.BedrockProvider", "varve-bedrock");

  private final String vendor;
  private final String adapter;
  private final String module;

  Wire(String vendor, String adapter, String module) {
    this.vendor = vendor;
    this.adapter = adapter;
    this.module = module;
  }

  String vendor() {
    return vendor;
  }

  /** The class that speaks it, which an application may not have. */
  String adapter() {
    return adapter;
  }

  /** What to add to have it. */
  String module() {
    return module;
  }

  /** As it is written in a file. */
  @Override
  public String toString() {
    return name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}
