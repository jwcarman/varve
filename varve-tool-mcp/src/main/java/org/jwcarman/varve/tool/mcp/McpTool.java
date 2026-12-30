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
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.util.Map;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;

/** One tool of an MCP server, asked with the SDK's client for the versions up to 2025-11-25. */
record McpTool(McpSyncClient client, ToolDescriptor descriptor) implements Tool {

  static McpTool of(McpSyncClient client, McpSchema.Tool tool) {
    return new McpTool(
        client,
        McpCalls.descriptor(
            tool.name(),
            tool.description(),
            tool.title(),
            tool.inputSchema(),
            tool.outputSchema()));
  }

  @Override
  public ToolResult call(ToolCall call) {
    return McpCalls.call(call, arguments -> call(call, arguments));
  }

  private ToolResult call(ToolCall call, Map<String, Object> arguments) {
    var request = CallToolRequest.builder(descriptor.name()).arguments(arguments).build();
    try {
      return McpResults.read(call, client.callTool(request));
    } catch (McpError e) {
      if (McpCalls.turnedDown(e.getJsonRpcError().code())) {
        return McpCalls.turnedDown(call, e.getMessage());
      }
      throw e;
    }
  }
}
