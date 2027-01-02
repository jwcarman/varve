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

/** What there is to say about one provider that speaks OpenAI's chat completions. */
public final class OpenAiChatProviderConfig extends OpenAiProviderConfig<OpenAiChatProviderConfig> {

  private boolean shapeInInstructions;

  OpenAiChatProviderConfig() {}

  @Override
  OpenAiChatProviderConfig self() {
    return this;
  }

  /**
   * For a server whose models stop calling tools when it enforces the shape of an answer, as LM
   * Studio's do, or one that cannot do both. When there are tools, the model is told the shape
   * instead, and usually keeps to it.
   */
  public OpenAiChatProviderConfig shapeInInstructions() {
    this.shapeInInstructions = true;
    return this;
  }

  OpenAiChatProvider build() {
    var properties = ownProperties();
    OpenAiSettings.check(properties, OpenAiSettings::chat, vendor());
    return new OpenAiChatProvider(
        connect(), vendor(), shapeInInstructions, properties, observations());
  }
}
