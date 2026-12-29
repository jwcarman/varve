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
package org.jwcarman.varve;

/** Whether the model may call the tools it is shown. */
public enum ToolChoice {
  /** It decides. */
  AUTO,
  /** It must answer now. The tools are still shown, so that the request begins as it did before. */
  ANSWER,
  /** It must call at least one. */
  REQUIRED
}
