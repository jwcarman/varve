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
package org.jwcarman.varve.tool.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

/** What a tool of an MCP server does alike, whichever of the SDK's clients asks for it. */
final class McpCalls {

  private static final TypeRef<Map<String, Object>> ARGUMENTS = new TypeRef<>() {};

  /** The server turned the call down, so nothing was done. Every protocol version has these. */
  private static final Set<Integer> TURNED_DOWN =
      Set.of(
          ErrorCodes.PARSE_ERROR,
          ErrorCodes.INVALID_REQUEST,
          ErrorCodes.METHOD_NOT_FOUND,
          ErrorCodes.INVALID_PARAMS);

  private McpCalls() {}

  /** A server need not describe a tool, but a model has to be told something. */
  static ToolDescriptor descriptor(
      String name,
      String description,
      String title,
      Map<String, Object> inputSchema,
      Map<String, Object> outputSchema) {
    var told =
        Stream.of(description, title)
            .flatMap(text -> Optional.ofNullable(text).stream())
            .filter(text -> !text.isBlank())
            .findFirst()
            .orElse(name);
    return new ToolDescriptor(
        name,
        told,
        new Schema(Json.written(inputSchema)),
        Optional.ofNullable(outputSchema).map(Json::written).map(Schema::new));
  }

  /** Asks the server, if the arguments are something it can be asked with. */
  static ToolResult call(ToolCall call, Function<Map<String, Object>, ToolResult> server) {
    return arguments(call)
        .map(server)
        .orElseGet(() -> ToolResult.failed(call, "The arguments are not a JSON object."));
  }

  static boolean turnedDown(int code) {
    return TURNED_DOWN.contains(code);
  }

  static ToolResult turnedDown(ToolCall call, String reason) {
    return ToolResult.failed(call, "The server turned the call down: " + reason);
  }

  private static Optional<Map<String, Object>> arguments(ToolCall call) {
    try {
      return Optional.ofNullable(
          McpJsonDefaults.getMapper().readValue(call.arguments(), ARGUMENTS));
    } catch (IOException _) {
      return Optional.empty();
    }
  }
}
