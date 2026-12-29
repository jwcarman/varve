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
import io.modelcontextprotocol.modern.McpSchema.CacheScope;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolRequest;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.transport.StdioMcpClientTransport;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A real MCP 2026-07-28 server in this JVM, talking over pipes in the stdio framing to the SDK's
 * client transport. Its tools may be changed while it runs.
 */
final class ModernMcpFixture implements AutoCloseable, McpSyncToolRepository {

  /** How many tools one page of the listing holds. */
  private static final int PAGE = 2;

  private static final long AN_HOUR = 3_600_000;

  private final List<McpSyncTool> tools = new CopyOnWriteArrayList<>();
  private final PipedOutputStream serverToClient = new PipedOutputStream();
  private final PipedOutputStream clientToServer = new PipedOutputStream();
  private final PipedInputStream serverIn;
  private final PipedInputStream clientIn;
  private final StdioMcpTransport server;

  ModernMcpFixture() {
    try {
      serverIn = new PipedInputStream(clientToServer, 1 << 16);
      clientIn = new PipedInputStream(serverToClient, 1 << 16);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var requests =
        McpServer.builder()
            .serverInfo(Implementation.builder("test", "1").build())
            .jsonMapper(McpJsonDefaults.getMapper())
            .feature(ToolsFeature.ofSync(this))
            .build();
    server = new StdioMcpTransport(requests, McpJsonDefaults.getMapper(), serverIn, serverToClient);
    server.start();
  }

  StdioMcpClientTransport transport() {
    return StdioMcpClientTransport.builder(clientIn, clientToServer).start();
  }

  void offer(McpSyncTool tool) {
    tools.add(tool);
  }

  void offer(Tool tool, Action action) {
    offer(McpSyncTool.of(tool, (_, request) -> McpSyncResponse.result(action.apply(request))));
  }

  void remove(String name) {
    tools.removeIf(tool -> tool.definition().name().equals(name));
  }

  /** Breaks the way back to the client, so that whatever it is waiting for never comes. */
  void hangUp() {
    try {
      serverToClient.close();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public ToolsPage list(McpRequestContext context, String cursor) {
    var all = tools.stream().map(McpSyncTool::definition).toList();
    var from = Integer.parseInt(Objects.requireNonNullElse(cursor, "0"));
    var to = Math.min(from + PAGE, all.size());
    var next = to < all.size() ? Integer.toString(to) : null;
    return new ToolsPage(all.subList(from, to), next, AN_HOUR, CacheScope.PUBLIC);
  }

  @Override
  public McpSyncTool find(McpRequestContext context, String name) {
    return tools.stream()
        .filter(tool -> tool.definition().name().equals(name))
        .findFirst()
        .orElse(null);
  }

  @Override
  public void close() {
    server.closeGracefully().block();
  }

  /** What a tool does, when it needs no more than the request. */
  @FunctionalInterface
  interface Action {
    CallToolOutcome apply(CallToolRequest request);
  }
}
