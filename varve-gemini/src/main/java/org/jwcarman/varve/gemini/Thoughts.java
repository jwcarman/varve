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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.google.genai.gaos.models.interactions.Step;
import com.google.genai.gaos.models.interactions.ThoughtStep;
import com.google.genai.gaos.utils.JSON;
import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.Block.VendorData;

/**
 * What a model was thinking, in a form that only Gemini can read. Google wants every one of them
 * back as it came, even from another of its models.
 */
final class Thoughts {

  private Thoughts() {}

  static VendorData kept(ThoughtStep thought) {
    return new VendorData(GeminiProvider.VENDOR, json(thought));
  }

  /** Nothing, if Gemini did not write it. */
  static Optional<Step> read(VendorData data) {
    if (!data.vendor().equals(GeminiProvider.VENDOR)) {
      return Optional.empty();
    }
    try {
      return Optional.ofNullable(JSON.getMapper().readValue(data.payload(), Step.class))
          .filter(ThoughtStep.class::isInstance);
    } catch (JsonProcessingException _) {
      return Optional.empty();
    }
  }

  /** Nothing, if it is not an object. */
  static Optional<Map<String, Object>> object(String json) {
    try {
      return Optional.ofNullable(JSON.getMapper().readValue(json, new TypeReference<>() {}));
    } catch (JsonProcessingException _) {
      return Optional.empty();
    }
  }

  static String json(Object value) {
    try {
      return JSON.getMapper().writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
