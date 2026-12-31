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

import java.util.List;
import org.jwcarman.varve.VendorProperty;

/** What can be set for Gemini. */
public final class GeminiProperties {

  /** If this is not set, each model has its own. */
  public static final VendorProperty<GeminiThinkingLevel> THINKING_LEVEL =
      VendorProperty.ofEnum("gemini.thinking_level", GeminiThinkingLevel.class);

  /** Whether to send a summary of what it thought. It is heard as thinking. */
  public static final VendorProperty<GeminiThinkingSummaries> THINKING_SUMMARIES =
      VendorProperty.ofEnum("gemini.thinking_summaries", GeminiThinkingSummaries.class);

  public static final VendorProperty<GeminiServiceTier> SERVICE_TIER =
      VendorProperty.ofEnum("gemini.service_tier", GeminiServiceTier.class);

  static final String PREFIX = "gemini.";
  static final List<VendorProperty<?>> SUPPORTED =
      List.of(THINKING_LEVEL, THINKING_SUMMARIES, SERVICE_TIER);

  private GeminiProperties() {}
}
