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

import java.util.List;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

/** Something the model may ask for, and that can be done. */
public interface Tool extends ToolSource {

  /** What the model is told about it. */
  ToolDescriptor descriptor();

  /**
   * Does it.
   *
   * <p>If it cannot be done, or the arguments make no sense, return {@link ToolResult#failed}, and
   * the model is told why. Throw only when something broke, so that whoever called does not take
   * something for undone when nobody knows.
   *
   * @param call its arguments are JSON that nothing has checked
   * @return the result of this call, and no other
   */
  ToolResult call(ToolCall call);

  /** Only this one. */
  @Override
  default List<Tool> tools() {
    return List.of(this);
  }
}
