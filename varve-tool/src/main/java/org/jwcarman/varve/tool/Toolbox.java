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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

/**
 * Tools that are offered together, each found by its name.
 *
 * <p>It does one call when it is asked to. Whether to, how many at once, and whether to try again
 * is for whoever asks.
 */
public final class Toolbox {

  private final Map<String, Tool> tools = new LinkedHashMap<>();
  private final List<ToolDescriptor> descriptors;

  private Toolbox(List<? extends Tool> tools) {
    // Asked for only once, so that what the model is shown is what can be found.
    this.descriptors = tools.stream().map(Tool::descriptor).toList();
    for (int i = 0; i < tools.size(); i++) {
      var name = descriptors.get(i).name();
      if (this.tools.put(name, tools.get(i)) != null) {
        throw new IllegalArgumentException("two tools have the same name: " + name);
      }
    }
  }

  /**
   * @throws IllegalArgumentException if two have the same name
   */
  public static Toolbox of(Tool... tools) {
    return of(List.of(tools));
  }

  /**
   * @throws IllegalArgumentException if two have the same name
   */
  public static Toolbox of(List<? extends Tool> tools) {
    return new Toolbox(List.copyOf(tools));
  }

  /** What to show the model, in the order the tools were given. */
  public List<ToolDescriptor> descriptors() {
    return descriptors;
  }

  /**
   * Has the tool it names do it. If there is none the result is a failure, since models do make
   * names up. Whatever the tool throws is thrown.
   */
  public ToolResult call(ToolCall call) {
    var tool = tools.get(call.tool());
    return tool == null
        ? ToolResult.failed(call, "There is no tool called " + call.tool() + ".")
        : tool.call(call);
  }
}
