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

import java.util.Objects;
import java.util.OptionalInt;

/**
 * What a call used, in tokens. A count the vendor did not give is empty, which is not zero.
 *
 * @param model which model, as the vendor reported it
 * @param input everything read, including what came from or went into a cache
 * @param output everything written, including reasoning
 */
public record Usage(
    String model,
    OptionalInt input,
    OptionalInt output,
    OptionalInt cacheRead,
    OptionalInt cacheWrite,
    OptionalInt reasoning) {

  public Usage {
    Check.required(model, "a model");
    Objects.requireNonNull(input, "input");
    Objects.requireNonNull(output, "output");
    Objects.requireNonNull(cacheRead, "cacheRead");
    Objects.requireNonNull(cacheWrite, "cacheWrite");
    Objects.requireNonNull(reasoning, "reasoning");
  }

  public static Usage unreported(String model) {
    var none = OptionalInt.empty();
    return new Usage(model, none, none, none, none, none);
  }
}
