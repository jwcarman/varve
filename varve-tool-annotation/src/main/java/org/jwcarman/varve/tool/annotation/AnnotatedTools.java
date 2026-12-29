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

import java.util.List;
import org.jwcarman.varve.Customizer;
import org.jwcarman.varve.tool.Tool;
import org.jwcarman.varve.tool.ToolSource;

/**
 * Tools made of the methods of an object that are a {@link ToolMethod}, in the order of their
 * names.
 *
 * <p>What a method returns is the result: text as it is, pictures and documents as they are,
 * nothing for {@code void}, {@code null} or an empty {@code Optional}, and anything else as JSON. A
 * method may take the {@code ToolCall} and return a {@code ToolResult}, which is how it says that
 * it could not do something. Whatever it throws is thrown.
 */
public final class AnnotatedTools implements ToolSource {

  private final List<Tool> tools;

  AnnotatedTools(List<Tool> tools) {
    this.tools = tools;
  }

  /**
   * @throws IllegalArgumentException if there are none, or one cannot be a tool
   */
  public static AnnotatedTools of(Object target) {
    return of(target, _ -> {});
  }

  /**
   * @throws IllegalArgumentException if there are none, or one cannot be a tool
   */
  public static AnnotatedTools of(Object target, Customizer<AnnotatedToolsConfig> customizer) {
    var config = new AnnotatedToolsConfig();
    customizer.customize(config);
    return config.build(target);
  }

  @Override
  public List<Tool> tools() {
    return tools;
  }
}
