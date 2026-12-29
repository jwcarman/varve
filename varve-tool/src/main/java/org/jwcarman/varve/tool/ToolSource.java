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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import org.jwcarman.varve.ToolDescriptor;

/** Tools that belong together. A {@link Tool} is a source of itself. */
@FunctionalInterface
public interface ToolSource {

  /** Every tool it has now. */
  List<Tool> tools();

  /**
   * Those of its tools that have one of these names, in the order it has them. Asking for its tools
   * throws an {@link IllegalArgumentException} if it has none of some name.
   */
  default ToolSource only(String... names) {
    var wanted = List.of(names);
    return () -> {
      var found =
          tools().stream().filter(tool -> wanted.contains(tool.descriptor().name())).toList();
      var missing = new ArrayList<>(wanted);
      missing.removeAll(found.stream().map(tool -> tool.descriptor().name()).toList());
      if (!missing.isEmpty()) {
        throw new IllegalArgumentException("no tool is called " + String.join(", ", missing));
      }
      return found;
    };
  }

  /** Those of its tools that this keeps, in the order it has them. */
  default ToolSource filtered(Predicate<ToolDescriptor> kept) {
    Objects.requireNonNull(kept, "kept");
    return () -> tools().stream().filter(tool -> kept.test(tool.descriptor())).toList();
  }
}
