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

import java.util.List;
import org.jwcarman.varve.VendorProperty;

/** What can be set for Bedrock. Which of these a model allows is up to the model. */
public final class BedrockProperties {

  public static final VendorProperty<Float> TEMPERATURE =
      VendorProperty.ofFloat("bedrock.inferenceConfig.temperature");

  public static final VendorProperty<Float> TOP_P =
      VendorProperty.ofFloat("bedrock.inferenceConfig.topP");

  public static final VendorProperty<BedrockEffort> EFFORT =
      VendorProperty.ofEnum("bedrock.outputConfig.effort", BedrockEffort.class);

  /** Only for Claude. If this is not set, it does whatever it does when nobody says anything. */
  public static final VendorProperty<BedrockThinkingType> THINKING_TYPE =
      VendorProperty.ofEnum("bedrock.thinking.type", BedrockThinkingType.class);

  /** Disabled unless this says otherwise, since a model that cannot do it turns the call away. */
  public static final VendorProperty<BedrockCacheTtl> CACHE_TTL =
      VendorProperty.ofEnum("bedrock.cachePoint.ttl", BedrockCacheTtl.class);

  public static final VendorProperty<BedrockServiceTier> SERVICE_TIER =
      VendorProperty.ofEnum("bedrock.serviceTier", BedrockServiceTier.class);

  static final String PREFIX = "bedrock.";
  static final List<VendorProperty<?>> SUPPORTED =
      List.of(TEMPERATURE, TOP_P, EFFORT, THINKING_TYPE, CACHE_TTL, SERVICE_TIER);

  private BedrockProperties() {}
}
