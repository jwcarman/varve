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

import java.util.List;
import org.jwcarman.varve.VendorProperty;

/** What can be set for OpenAI, and for whoever else is asked in the same way. */
public final class OpenAiProperties {

  public static final VendorProperty<OpenAiReasoningEffort> REASONING_EFFORT =
      VendorProperty.ofEnum("openai.reasoning.effort", OpenAiReasoningEffort.class);

  /** Only for the Responses API. It is heard as thinking. */
  public static final VendorProperty<OpenAiReasoningSummary> REASONING_SUMMARY =
      VendorProperty.ofEnum("openai.reasoning.summary", OpenAiReasoningSummary.class);

  /**
   * Whether a tool's arguments are made to fit its schema. The Responses API always does so. Chat
   * completions do so only if asked, since not every server that speaks them can.
   */
  public static final VendorProperty<Boolean> TOOLS_STRICT =
      VendorProperty.ofBoolean("openai.tools.strict");

  public static final VendorProperty<OpenAiServiceTier> SERVICE_TIER =
      VendorProperty.ofEnum("openai.service_tier", OpenAiServiceTier.class);

  static final String PREFIX = "openai.";
  static final List<VendorProperty<?>> SUPPORTED =
      List.of(REASONING_EFFORT, REASONING_SUMMARY, TOOLS_STRICT, SERVICE_TIER);

  private OpenAiProperties() {}
}
