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
package org.jwcarman.varve.tool.annotation;

import java.util.Optional;
import org.jwcarman.methodical.ParameterInfo;
import org.jwcarman.methodical.ParameterResolutionException;
import org.jwcarman.methodical.ParameterResolver;
import org.jwcarman.methodical.jackson3.Jackson3ParameterResolver;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Takes a parameter from what the model filled in. That it cannot is the model's mistake, unlike
 * anything else that may go wrong before the method is called.
 */
record ArgumentResolver(Jackson3ParameterResolver json) implements ParameterResolver<JsonNode> {

  @Override
  public Optional<Binding<JsonNode>> bind(ParameterInfo info) {
    return json.bind(info).map(binding -> arguments -> resolve(info.name(), binding, arguments));
  }

  private static Object resolve(String name, Binding<JsonNode> binding, JsonNode arguments) {
    Object value;
    try {
      value = binding.resolve(arguments);
    } catch (ParameterResolutionException e) {
      throw new BadArgumentException("The argument " + name + " cannot be used: " + reason(e), e);
    }
    // Jackson makes nothing of an empty text where it wants a number.
    if (value == null && arguments.hasNonNull(name)) {
      throw new BadArgumentException("The argument " + name + " cannot be used: it is empty", null);
    }
    return value;
  }

  /** Without where it was in the JSON, which is no help to a model. */
  private static String reason(ParameterResolutionException e) {
    return e.getCause() instanceof JacksonException cause
        ? cause.getOriginalMessage()
        : e.getMessage();
  }
}
