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
import java.util.function.Supplier;
import org.jwcarman.varve.tool.Tool;
import org.jwcarman.varve.tool.ToolSource;

/**
 * The tools of one MCP server.
 *
 * <p>The MCP Java SDK has two clients, which share no interface, and no one of them speaks every
 * version of the protocol. Give {@code of} the one that speaks your server's version:
 *
 * <ul>
 *   <li>{@code io.modelcontextprotocol.client.McpSyncClient} for servers up to 2025-11-25;
 *   <li>{@code io.modelcontextprotocol.modern.client.McpSyncClient} for servers that speak
 *       2026-07-28.
 * </ul>
 *
 * <p>The client is yours: you say how it connects and how long it waits, and when its tools are no
 * longer needed you close it, or for the 2026-07-28 client, which has nothing to close, its
 * transport.
 */
public final class McpToolSource implements ToolSource {

  private final Supplier<List<Tool>> listing;

  private McpToolSource(Supplier<List<Tool>> listing) {
    this.listing = listing;
  }

  /**
   * For a server that speaks MCP 2025-11-25 or earlier. A server that speaks only 2026-07-28
   * refuses this client.
   *
   * @param client connects when it is first used, if it has not yet
   */
  public static McpToolSource of(McpSyncClient client) {
    Objects.requireNonNull(client, "client");
    return new McpToolSource(() ->
        client.listTools().tools().stream().<Tool>map(tool -> McpTool.of(client, tool)).toList());
  }

  /**
   * For a server that speaks MCP 2026-07-28. This client does not speak the earlier versions. The
   * SDK says that this API of its may still change in minor releases until its 3.0.
   *
   * <p>A tool that asks the user something is answered by the handler you gave the client's
   * builder, such as {@code formElicitation}. Without one, the call gives a failed result.
   *
   * @param client its list of tools is asked for anew each time, past what the client keeps
   */
  // Written in full: the two clients have the same simple name.
  public static McpToolSource of(io.modelcontextprotocol.modern.client.McpSyncClient client) {
    Objects.requireNonNull(client, "client");
    return new McpToolSource(() ->
        client.listTools().skipCache().list().tools().stream()
            .<Tool>map(tool -> ModernMcpTool.of(client, tool))
            .toList());
  }

  /** Asks the server every time. */
  @Override
  public List<Tool> tools() {
    return listing.get();
  }
}
