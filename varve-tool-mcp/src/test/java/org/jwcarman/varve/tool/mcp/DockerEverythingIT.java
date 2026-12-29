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

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Toolbox;
import org.testcontainers.images.RemoteDockerImage;
import org.testcontainers.utility.DockerImageName;

/** Against Docker's packaged "everything" server, which speaks an earlier MCP, over stdio. */
@DisplayNameGeneration(ReplaceUnderscores.class)
@EnabledIf("org.jwcarman.varve.tool.mcp.Docker#expected")
class DockerEverythingIT {

  private static final String IMAGE =
      "mcp/everything@sha256:330885a0c4b2eed6f0cd3aae0f0b37152ccdf2852e2f6af6d616a5d5c1e9817d";
  private static final String CONTAINER = "varve-it-everything-" + UUID.randomUUID();

  private static McpSyncClient client;
  private static Toolbox tools;

  @BeforeAll
  static void start() throws Exception {
    // Fetched first, so that the client's patience is not spent on the download.
    new RemoteDockerImage(DockerImageName.parse(IMAGE)).get();
    var command =
        ServerParameters.builder("docker")
            .args("run", "-i", "--rm", "--name", CONTAINER, IMAGE)
            .build();
    client = McpClient.sync(new StdioClientTransport(command, McpJsonDefaults.getMapper())).build();
    tools = Toolbox.of(McpToolSource.of(client));
  }

  /** The server does not stop when its input closes, so its container is removed by name. */
  @AfterAll
  static void stop() throws IOException, InterruptedException {
    if (client != null) {
      client.close();
    }
    new ProcessBuilder("docker", "rm", "-f", CONTAINER).inheritIO().start().waitFor();
  }

  @Test
  void offers_the_tools_of_the_server() {
    assertThat(tools.descriptors())
        .extracting(ToolDescriptor::name)
        .contains("echo", "getTinyImage");
  }

  @Test
  void calls_a_tool_with_arguments() {
    var call = new ToolCall("1", "echo", "{\"message\":\"Ada\"}");
    assertThat(tools.call(call)).isEqualTo(ToolResult.of(call, "Echo: Ada"));
  }

  @Test
  void brings_back_a_picture() {
    var result = tools.call(new ToolCall("1", "getTinyImage", "{}"));
    assertThat(result.failed()).isFalse();
    assertThat(result.content())
        .filteredOn(Media.class::isInstance)
        .singleElement()
        .extracting(block -> ((Media) block).mediaType())
        .isEqualTo("image/png");
  }
}
