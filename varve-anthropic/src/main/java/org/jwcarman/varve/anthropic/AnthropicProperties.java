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

import java.util.List;
import org.jwcarman.varve.VendorProperty;

/** What can be set for Anthropic. */
public final class AnthropicProperties {

  /** If this is not set, the model does whatever it does when nobody says anything. */
  public static final VendorProperty<AnthropicThinkingType> THINKING_TYPE =
      VendorProperty.ofEnum("anthropic.thinking.type", AnthropicThinkingType.class);

  /** Also turns thinking on. It is part of the most the model may write, so it must be less. */
  public static final VendorProperty<Integer> THINKING_BUDGET =
      VendorProperty.ofInteger("anthropic.thinking.budget_tokens");

  /** Five minutes, unless this says otherwise. */
  public static final VendorProperty<AnthropicCacheTtl> CACHE_TTL =
      VendorProperty.ofEnum("anthropic.cache_control.ttl", AnthropicCacheTtl.class);

  public static final VendorProperty<AnthropicEffort> EFFORT =
      VendorProperty.ofEnum("anthropic.effort", AnthropicEffort.class);

  public static final VendorProperty<AnthropicServiceTier> SERVICE_TIER =
      VendorProperty.ofEnum("anthropic.service_tier", AnthropicServiceTier.class);

  static final String PREFIX = "anthropic.";
  static final List<VendorProperty<?>> SUPPORTED =
      List.of(THINKING_TYPE, THINKING_BUDGET, CACHE_TTL, EFFORT, SERVICE_TIER);

  private AnthropicProperties() {}
}
