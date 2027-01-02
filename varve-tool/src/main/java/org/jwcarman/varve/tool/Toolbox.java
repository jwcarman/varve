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
package org.jwcarman.varve.tool;

import io.micrometer.observation.ObservationRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.observation.ToolObservation;

/**
 * Tools that are offered together, each found by its name.
 *
 * <p>It does one call when it is asked to. Whether to, how many at once, and whether to try again
 * is for whoever asks.
 */
public final class Toolbox {

  /** Each asked only once what it is, so that what the model is shown is what can be found. */
  private record Offered(ToolDescriptor descriptor, Tool tool) {}

  private final Map<String, Offered> tools;
  private final ObservationRegistry observations;

  private Toolbox(Map<String, Offered> tools, ObservationRegistry observations) {
    this.tools = tools;
    this.observations = observations;
  }

  /**
   * @param sources asked for their tools now, and not again
   * @throws IllegalArgumentException if two tools have the same name
   */
  public static Toolbox of(ToolSource... sources) {
    return of(List.of(sources));
  }

  /**
   * @param sources asked for their tools now, and not again
   * @throws IllegalArgumentException if two tools have the same name
   */
  public static Toolbox of(List<? extends ToolSource> sources) {
    var tools = new LinkedHashMap<String, Offered>();
    sources.stream()
        .flatMap(source -> source.tools().stream())
        .map(tool -> new Offered(tool.descriptor(), tool))
        .forEach(it -> {
          if (tools.put(it.descriptor().name(), it) != null) {
            throw new IllegalArgumentException(
                "two tools have the same name: " + it.descriptor().name());
          }
        });
    return new Toolbox(tools, ObservationRegistry.NOOP);
  }

  /** The same tools, with every call to one reported, for metrics and traces. */
  public Toolbox withObservations(ObservationRegistry registry) {
    return new Toolbox(tools, Objects.requireNonNull(registry, "registry"));
  }

  /** What to show the model, in the order the tools were given. */
  public List<ToolDescriptor> descriptors() {
    return tools.values().stream().map(Offered::descriptor).toList();
  }

  /**
   * Has the tool it names do it. If there is none the result is a failure, since models do make
   * names up. Whatever the tool throws is thrown.
   */
  public ToolResult call(ToolCall call) {
    var offered = tools.get(call.tool());
    if (offered == null) {
      // Not reported, or a model could make up any number of metrics.
      return ToolResult.failed(call, "There is no tool called " + call.tool() + ".");
    }
    return new ToolObservation(offered.descriptor(), call)
        .observe(observations, () -> offered.tool().call(call));
  }
}
