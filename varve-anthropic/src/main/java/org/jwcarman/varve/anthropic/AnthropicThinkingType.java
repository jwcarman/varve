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

/** Whether, and how, a model thinks before it answers. Not every model allows every one. */
public enum AnthropicThinkingType {
  /** Up to a budget. Only for older models. */
  ENABLED,
  /** Not at all. Some newer models cannot be stopped, and turn this away. */
  DISABLED,
  /** As much as it sees fit. */
  ADAPTIVE,
  /** Only short notes between one tool call and the next. */
  BETWEEN_TOOLS
}
