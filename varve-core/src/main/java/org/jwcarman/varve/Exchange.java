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
import java.util.stream.Collectors;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;

/**
 * The model called some tools, and this is what came back.
 *
 * @param request everything it said while asking, in order
 * @param ambient how things were when the model saw the results. See {@link Turn#withAmbient}.
 */
public record Exchange(
    List<ToolCallContent> request, List<ToolResult> results, List<Section> ambient) {

  public Exchange {
    request = List.copyOf(request);
    results = List.copyOf(results);
    ambient = List.copyOf(ambient);
    // Every vendor turns away a call without a result, and a result without a call.
    var asked = calls(request).stream().map(ToolCall::id).collect(Collectors.toSet());
    var answered = results.stream().map(ToolResult::callId).collect(Collectors.toSet());
    if (asked.isEmpty() || !asked.equals(answered) || results.size() != calls(request).size()) {
      throw new IllegalArgumentException(
          "each call needs one result: called " + asked + ", have " + answered);
    }
  }

  /**
   * How things were at the time, in place of whatever it had. For the newest one, {@link
   * Turn#withAmbient} does this.
   */
  public Exchange withAmbient(List<Section> now) {
    return new Exchange(request, results, now);
  }

  public List<ToolCall> calls() {
    return calls(request);
  }

  static List<ToolCall> calls(List<ToolCallContent> content) {
    return content.stream().filter(ToolCall.class::isInstance).map(ToolCall.class::cast).toList();
  }
}
