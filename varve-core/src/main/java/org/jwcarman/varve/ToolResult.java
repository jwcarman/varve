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

import java.util.List;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;

/**
 * What came of a call.
 *
 * @param content may be nothing
 * @param failed whether the content says what went wrong
 */
public record ToolResult(String callId, List<ToolResultContent> content, boolean failed) {

  public ToolResult {
    Check.required(callId, "a call's id");
    content = List.copyOf(content);
  }

  /** Its words, without any pictures or documents. Empty if there are none. */
  public String text() {
    return Check.textOf(content);
  }

  public static ToolResult of(ToolCall call, String text) {
    return of(call, text.isEmpty() ? List.of() : List.of(new Text(text)));
  }

  public static ToolResult of(ToolCall call, List<ToolResultContent> content) {
    return new ToolResult(call.id(), content, false);
  }

  public static ToolResult failed(ToolCall call, String reason) {
    return new ToolResult(call.id(), List.of(new Text(reason)), true);
  }
}
