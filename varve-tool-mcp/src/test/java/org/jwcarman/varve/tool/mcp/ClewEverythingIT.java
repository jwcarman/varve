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

import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Toolbox;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** Against Clew's packaged "everything" server, which speaks only MCP 2026-07-28, over HTTP. */
@DisplayNameGeneration(ReplaceUnderscores.class)
@EnabledIf("org.jwcarman.varve.tool.mcp.Docker#expected")
class ClewEverythingIT {

  private static final DockerImageName IMAGE =
      DockerImageName.parse("ghcr.io/jwcarman/clew-everything:0.7.0");

  private static GenericContainer<?> server;
  private static Toolbox tools;

  @BeforeAll
  static void start() {
    server =
        new GenericContainer<>(IMAGE)
            .withExposedPorts(8080)
            .waitingFor(Wait.forLogMessage(".*Started EverythingHttpApp.*", 1));
    server.start();
    var url = "http://" + server.getHost() + ":" + server.getMappedPort(8080) + "/mcp";
    McpSyncClient client =
        McpClient.sync(HttpClientMcpTransport.builder(url).build())
            .roundTimeout(Duration.ofSeconds(30))
            .build();
    tools = Toolbox.of(McpToolSource.of(client));
  }

  @AfterAll
  static void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private static ToolCall call(String name, String arguments) {
    return new ToolCall("1", name, arguments);
  }

  @Test
  void offers_the_tools_of_the_server() {
    assertThat(tools.descriptors())
        .extracting(ToolDescriptor::name)
        .contains("measure_thread", "describe_room", "pull_the_thread", "plan_expedition");
  }

  @Test
  void calls_a_tool_with_arguments() {
    var call = call("measure_thread", "{\"corridors\":3}");
    assertThat(tools.call(call))
        .isEqualTo(ToolResult.of(call, "3 corridors take 90 metres of thread."));
  }

  @Test
  void calls_a_tool_with_structured_output() {
    var call = call("describe_room", "{\"room\":\"hall-of-echoes\"}");
    assertThat(tools.call(call))
        .isEqualTo(
            ToolResult.of(
                call,
                "The Hall of Echoes has exits to entrance, gallery-of-masks and sunken-stair."));
  }

  @Test
  void passes_on_that_a_tool_failed() {
    var call = call("pull_the_thread", "{}");
    assertThat(tools.call(call))
        .isEqualTo(
            ToolResult.failed(
                call,
                "The thread snagged in the Hall of Echoes. Free it with walk_the_labyrinth."));
  }

  @Test
  void fails_a_call_that_would_have_to_ask_the_user() {
    var call = call("plan_expedition", "{}");
    assertThat(tools.call(call))
        .isEqualTo(
            ToolResult.failed(
                call,
                "The tool needs input that this application cannot give, so it did not finish: "
                    + "Missing required client capability"));
  }
}
