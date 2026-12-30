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
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Toolbox;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Against the MCP project's own "everything" server, which speaks 2026-07-28 and what came before
 * at one address. Nobody publishes an up-to-date image of it, so a Node image gets it from npm.
 */
@DisplayNameGeneration(ReplaceUnderscores.class)
@EnabledIf("org.jwcarman.varve.tool.mcp.Docker#expected")
class EverythingIT {

  private static final String SERVER = "@modelcontextprotocol/server-everything@2.5.1";

  /** 24-alpine. */
  private static final DockerImageName NODE =
      DockerImageName.parse(
          "node@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f");

  private static final int PORT = 3001;
  private static final Duration PATIENCE = Duration.ofSeconds(30);

  private static GenericContainer<?> server;

  @BeforeAll
  static void start() {
    server =
        new GenericContainer<>(NODE)
            .withEnv("HOST", "0.0.0.0")
            .withEnv("PORT", String.valueOf(PORT))
            .withCommand("npx", "--yes", "--ignore-scripts", SERVER, "streamableHttp")
            .withExposedPorts(PORT)
            .waitingFor(
                Wait.forLogMessage(".*listening on.*", 1)
                    .withStartupTimeout(Duration.ofMinutes(2)));
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private static String address() {
    return "http://" + server.getHost() + ":" + server.getMappedPort(PORT);
  }

  private static ToolCall call(String name, String arguments) {
    return new ToolCall("1", name, arguments);
  }

  /** What has to be so whichever client asks. */
  abstract static class Either {

    final Toolbox tools;

    Either(McpToolSource source) {
      tools = Toolbox.of(source);
    }

    @Test
    void offers_the_tools_of_the_server() {
      assertThat(tools.descriptors())
          .extracting(ToolDescriptor::name)
          .contains("echo", "get-structured-content", "get-tiny-image");
    }

    @Test
    void calls_a_tool_with_arguments() {
      var call = call("echo", "{\"message\":\"Ada\"}");
      assertThat(tools.call(call)).isEqualTo(ToolResult.of(call, "Echo: Ada"));
    }

    @Test
    void brings_back_a_picture() {
      var result = tools.call(call("get-tiny-image", "{}"));
      assertThat(result.failed()).isFalse();
      assertThat(result.content())
          .filteredOn(Media.class::isInstance)
          .singleElement()
          .extracting(block -> ((Media) block).mediaType())
          .isEqualTo("image/png");
    }

    @Test
    void knows_the_shape_of_the_text_that_comes_back() throws IOException {
      var shape =
          tools.descriptors().stream()
              .filter(tool -> tool.name().equals("get-structured-content"))
              .findFirst()
              .flatMap(ToolDescriptor::output)
              .orElseThrow();
      var result = tools.call(call("get-structured-content", "{\"location\":\"New York\"}"));
      assertThat(result.failed()).isFalse();
      assertThat(result.content()).singleElement().isInstanceOf(Text.class);
      Object[] fields = {"temperature", "conditions", "humidity"};
      assertThat(object(((Text) result.content().getFirst()).text())).containsOnlyKeys(fields);
      assertThat(object(shape.json()).get("properties"))
          .asInstanceOf(InstanceOfAssertFactories.MAP)
          .containsOnlyKeys(fields);
    }

    private static Map<Object, Object> object(String json) throws IOException {
      return McpJsonDefaults.getMapper().readValue(json, new TypeRef<>() {});
    }

    @Test
    void passes_on_that_a_tool_failed() {
      var result = tools.call(call("get-structured-content", "{\"location\":\"Mars\"}"));
      assertThat(result.failed()).isTrue();
      assertThat(result.content().toString()).contains("location");
    }
  }

  @Nested
  class With_the_client_for_2025_11_25_and_earlier extends Either {

    private final McpSyncClient client;

    With_the_client_for_2025_11_25_and_earlier() {
      var made =
          McpClient.sync(
                  HttpClientStreamableHttpTransport.builder(address()).endpoint("/mcp").build())
              .requestTimeout(PATIENCE)
              .build();
      client = made;
      super(McpToolSource.of(made));
    }

    @AfterEach
    void close() {
      client.close();
    }
  }

  @Nested
  class With_the_client_for_2026_07_28 extends Either {

    With_the_client_for_2026_07_28() {
      // Named in full, since the other client's class has the same name.
      super(
          McpToolSource.of(
              io.modelcontextprotocol.modern.client.McpClient.sync(
                      HttpClientMcpTransport.builder(address() + "/mcp").build())
                  .roundTimeout(PATIENCE)
                  .build()));
    }

    @Test
    void fails_a_call_that_would_have_to_ask_the_user() {
      var result = tools.call(call("trigger-elicitation-request", "{}"));
      assertThat(result.failed()).isTrue();
      assertThat(result.content().toString())
          .contains("The tool needs input that this application cannot give");
    }
  }
}
