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
import java.util.List;
import java.util.Objects;
import org.jwcarman.varve.tool.Tool;
import org.jwcarman.varve.tool.ToolSource;

/**
 * The tools of one MCP server.
 *
 * <p>The client is yours: you say how it connects and how long it waits, and you close it when its
 * tools are no longer needed.
 */
public final class McpToolSource implements ToolSource {

  private final McpSyncClient client;

  private McpToolSource(McpSyncClient client) {
    this.client = Objects.requireNonNull(client, "client");
  }

  /**
   * @param client connects when it is first used, if it has not yet
   */
  public static McpToolSource of(McpSyncClient client) {
    return new McpToolSource(client);
  }

  /** Asks the server every time. */
  @Override
  public List<Tool> tools() {
    return client.listTools().tools().stream().<Tool>map(tool -> McpTool.of(client, tool)).toList();
  }
}
