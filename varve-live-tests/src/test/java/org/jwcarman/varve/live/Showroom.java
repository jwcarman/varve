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
package org.jwcarman.varve.live;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jwcarman.varve.tool.annotation.ToolMethod;

/** A tool with limits of every kind on what may be filled in, and with an example. */
final class Showroom {

  record Visitor(
      @Schema(description = "The customer's code, as they gave it", example = "QX1234")
          @Pattern(regexp = "[A-Z]{2}[0-9]{4}")
          String code,
      @Schema(description = "How many people come") @Min(1) @Max(12) int people) {}

  record Visit(
      Visitor visitor, List<String> topics, BigDecimal budget, Map<String, String> wishes) {}

  final List<Visit> booked = new ArrayList<>();

  @ToolMethod("Books a visit to the showroom.")
  String bookVisit(
      @Parameter(description = "Who comes") Visitor visitor,
      @Parameter(description = "What they want to see, each in one lower case word")
          @Size(min = 1, max = 3)
          List<@NotBlank @Size(max = 20) String> topics,
      @Parameter(description = "What they want to spend at most") @Positive BigDecimal budget,
      @Parameter(description = "The value of each wish, by its name") @Size(min = 1, max = 5)
          Map<String, String> wishes) {
    booked.add(new Visit(visitor, topics, budget, wishes));
    return "Booked";
  }
}
