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

import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpInputHandlerMissingException;
import io.modelcontextprotocol.modern.client.McpMissingClientCapabilityException;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import java.util.Map;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;

/**
 * One tool of an MCP server, asked with the SDK's client for 2026-07-28.
 *
 * <p>A lost response, a timeout and any other error that does not say the call was turned down are
 * thrown as the client throws them, because the work may have been done.
 */
record ModernMcpTool(McpSyncClient client, McpSchema.Tool tool, ToolDescriptor descriptor)
    implements Tool {

  static ModernMcpTool of(McpSyncClient client, McpSchema.Tool tool) {
    return new ModernMcpTool(
        client,
        tool,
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
    try {
      return ModernMcpResults.read(call, client.tool(tool).arguments(arguments).call());
    } catch (McpInputHandlerMissingException | McpMissingClientCapabilityException e) {
      // The server asked for input, or said it would have to: either way the tool stopped there.
      return ToolResult.failed(
          call,
          "The tool needs input that this application cannot give, so it did not finish: "
              + e.getMessage());
    } catch (McpException e) {
      if (McpCalls.turnedDown(e.error().code())) {
        return McpCalls.turnedDown(call, e.getMessage());
      }
      throw e;
    }
  }
}
