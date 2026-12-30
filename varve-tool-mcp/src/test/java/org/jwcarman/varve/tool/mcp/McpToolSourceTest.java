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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Toolbox;

/** Against a real server, which talks to a real client in the same JVM. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class McpToolSourceTest {

  private static final Map<String, Object> NAMED =
      Map.of("type", "object", "properties", Map.of("name", Map.of("type", "string")));
  private static final ToolCall GREET = new ToolCall("1", "greet", "{\"name\":\"Ada\"}");

  private final McpSyncServer server;
  private final McpSyncClient client;
  private final McpToolSource source;

  McpToolSourceTest() {
    var pair = InMemoryMcpTransport.open(McpJsonDefaults.getMapper());
    server =
        McpServer.sync(pair.server())
            .serverInfo("test", "1")
            .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
            .build();
    client = McpClient.sync(pair.client()).requestTimeout(Duration.ofSeconds(2)).build();
    source = McpToolSource.of(client);
  }

  @AfterEach
  void close() {
    client.close();
    server.close();
  }

  private void offer(McpSchema.Tool tool, Function<CallToolRequest, CallToolResult> action) {
    server.addTool(
        SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((_, request) -> action.apply(request))
            .build());
  }

  private void offerGreet(Function<CallToolRequest, CallToolResult> action) {
    offer(McpSchema.Tool.builder("greet", NAMED).description("Says hello.").build(), action);
  }

  private static CallToolResult said(String text) {
    return CallToolResult.builder().textContent(List.of(text)).build();
  }

  @Test
  void offers_what_the_server_offers() {
    offerGreet(_ -> said("hello"));
    offer(McpSchema.Tool.builder("leave", NAMED).title("Says goodbye.").build(), _ -> said("bye"));
    offer(McpSchema.Tool.builder("wait", NAMED).description(" ").build(), _ -> said("..."));
    var descriptors = Toolbox.of(source).descriptors();
    assertThat(descriptors)
        .extracting(ToolDescriptor::name, ToolDescriptor::description)
        .containsExactlyInAnyOrder(
            tuple("greet", "Says hello."), tuple("leave", "Says goodbye."), tuple("wait", "wait"));
    assertThat(descriptors)
        .extracting(ToolDescriptor::arguments)
        .allSatisfy(schema -> assertThat(read(schema)).isEqualTo(NAMED));
  }

  private static Object read(Schema schema) throws IOException {
    return McpJsonDefaults.getMapper().readValue(schema.json(), Map.class);
  }

  @Test
  void passes_on_the_shape_of_a_result_and_the_text_as_the_server_wrote_it() throws IOException {
    offer(
        McpSchema.Tool.builder("greet", NAMED).outputSchema(NAMED).build(),
        _ ->
            CallToolResult.builder()
                .textContent(List.of("Hello, Ada"))
                .structuredContent(Map.of("name", "Ada"))
                .build());
    var tools = Toolbox.of(source);
    assertThat(read(tools.descriptors().getFirst().output().orElseThrow())).isEqualTo(NAMED);
    assertThat(tools.call(GREET)).isEqualTo(ToolResult.of(GREET, "Hello, Ada"));
  }

  @Test
  void says_nothing_of_the_shape_of_a_result_if_the_server_does_not() {
    offerGreet(_ -> said("hello"));
    assertThat(Toolbox.of(source).descriptors().getFirst().output()).isEmpty();
  }

  @Test
  void has_the_server_answer_a_call() {
    offerGreet(request -> said("Hello, " + request.arguments().get("name")));
    assertThat(Toolbox.of(source).call(GREET)).isEqualTo(ToolResult.of(GREET, "Hello, Ada"));
  }

  @Test
  void asks_for_the_tools_every_time() {
    offerGreet(_ -> said("hello"));
    assertThat(source.tools()).hasSize(1);
    server.removeTool("greet");
    assertThat(source.tools()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "{", "[1]", "null"})
  void does_not_bother_the_server_with_arguments_that_are_no_object(String arguments) {
    offerGreet(_ -> said("hello"));
    var call = new ToolCall("1", "greet", arguments);
    assertThat(Toolbox.of(source).call(call))
        .isEqualTo(ToolResult.failed(call, "The arguments are not a JSON object."));
  }

  @Test
  void tells_the_model_when_the_server_turns_a_call_down() {
    offerGreet(_ -> said("hello"));
    var tools = Toolbox.of(source);
    server.removeTool("greet");
    var result = tools.call(GREET);
    assertThat(result.failed()).isTrue();
    assertThat(result.content().toString()).contains("turned the call down");
  }

  @Test
  void does_not_hide_that_something_broke_on_the_server() {
    offerGreet(_ -> {
      throw McpError.builder(ErrorCodes.INTERNAL_ERROR).message("lost the disk").build();
    });
    var tools = Toolbox.of(source);
    assertThatThrownBy(() -> tools.call(GREET))
        .isInstanceOf(McpError.class)
        .hasMessageContaining("lost the disk");
  }

  @Test
  void does_not_hide_that_nobody_answered_in_time() {
    var never = new CountDownLatch(1);
    offerGreet(_ -> {
      try {
        never.await();
      } catch (InterruptedException _) {
        Thread.currentThread().interrupt();
      }
      return said("too late");
    });
    var tools = Toolbox.of(source);
    assertThatThrownBy(() -> tools.call(GREET)).hasRootCauseInstanceOf(TimeoutException.class);
    never.countDown();
  }

  @Test
  void cannot_be_used_once_its_client_is_closed() {
    offerGreet(_ -> said("hello"));
    var tools = Toolbox.of(source);
    client.close();
    assertThatThrownBy(() -> tools.call(GREET)).isInstanceOf(RuntimeException.class);
  }
}
