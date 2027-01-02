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
package org.jwcarman.varve.observation;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Optional;
import java.util.function.Supplier;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

/** One tool doing what it was asked, as metrics and traces are told of it. */
public final class ToolObservation extends Observation.Context {

  private static final String DURATION = "gen_ai.execute_tool.duration";

  private final Telemetry telemetry;

  public ToolObservation(ToolDescriptor tool, ToolCall call) {
    telemetry = new Telemetry(DURATION, "execute_tool " + tool.name());
    telemetry.low("gen_ai.tool.name", tool.name());
    telemetry.low("gen_ai.tool.type", "function");
    // The conventions do not have it on the metric.
    telemetry.high("gen_ai.operation.name", "execute_tool");
    telemetry.high("gen_ai.tool.call.id", call.id());
    telemetry.high("gen_ai.tool.description", tool.description());
  }

  /**
   * Has it done, and reports it.
   *
   * @param registry where to, which may be {@link ObservationRegistry#NOOP}
   */
  public ToolResult observe(ObservationRegistry registry, Supplier<ToolResult> work) {
    // What it says went wrong may be anything, so it is not passed on.
    return telemetry.observe(
        this,
        registry,
        work,
        result -> result.failed() ? Optional.of("the tool said that it failed") : Optional.empty());
  }

  Telemetry telemetry() {
    return telemetry;
  }
}
