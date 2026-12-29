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

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;

/** One tool of an MCP server. */
record McpTool(McpSyncClient client, ToolDescriptor descriptor) implements Tool {

  private static final TypeRef<Map<String, Object>> ARGUMENTS = new TypeRef<>() {};

  /** The server turned the call down, so nothing was done. */
  private static final Set<Integer> TURNED_DOWN =
      Set.of(
          ErrorCodes.PARSE_ERROR,
          ErrorCodes.INVALID_REQUEST,
          ErrorCodes.METHOD_NOT_FOUND,
          ErrorCodes.INVALID_PARAMS);

  static McpTool of(McpSyncClient client, McpSchema.Tool tool) {
    return new McpTool(
        client,
        new ToolDescriptor(
            tool.name(), description(tool), new Schema(Json.written(tool.inputSchema()))));
  }

  /** A server need not describe a tool, but a model has to be told something. */
  private static String description(McpSchema.Tool tool) {
    return Stream.of(tool.description(), tool.title())
        .flatMap(text -> Optional.ofNullable(text).stream())
        .filter(text -> !text.isBlank())
        .findFirst()
        .orElse(tool.name());
  }

  @Override
  public ToolResult call(ToolCall call) {
    return arguments(call)
        .map(arguments -> call(call, arguments))
        .orElseGet(() -> ToolResult.failed(call, "The arguments are not a JSON object."));
  }

  private ToolResult call(ToolCall call, Map<String, Object> arguments) {
    var request = CallToolRequest.builder(descriptor.name()).arguments(arguments).build();
    try {
      return McpResults.read(call, client.callTool(request));
    } catch (McpError e) {
      if (TURNED_DOWN.contains(e.getJsonRpcError().code())) {
        return ToolResult.failed(call, "The server turned the call down: " + e.getMessage());
      }
      throw e;
    }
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
