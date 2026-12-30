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

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCMessage;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolRequest;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.modern.McpSchema.ElicitFormRequest;
import io.modelcontextprotocol.modern.McpSchema.ElicitResult;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.InputRequiredResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpResponseLostException;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.McpTimeoutException;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import io.modelcontextprotocol.modern.client.transport.McpTransportRequest;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Toolbox;
import reactor.core.publisher.Flux;

/** The tools of a server that speaks MCP 2026-07-28, asked through the SDK's modern client. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ModernMcpToolSourceTest {

  private static final Map<String, Object> NAMED =
      Map.of("type", "object", "properties", Map.of("name", Map.of("type", "string")));
  private static final ToolCall GREET = new ToolCall("1", "greet", "{\"name\":\"Ada\"}");
  private static final Tool GREETING = Tool.builder("greet", NAMED).build();
  private static final String COULD_NOT_ANSWER =
      "The tool needs input that this application cannot give, so it did not finish: ";

  private final ModernMcpFixture server = new ModernMcpFixture();

  @AfterEach
  void close() {
    server.close();
  }

  /** One client for each server, since a pipe takes one reader. */
  private McpSyncClient client() {
    return McpClient.sync(server.transport()).roundTimeout(Duration.ofSeconds(5)).build();
  }

  private Toolbox tools() {
    return Toolbox.of(McpToolSource.of(client()));
  }

  private static CallToolResult said(String text) {
    return CallToolResult.builder().addContent(TextContent.builder(text).build()).build();
  }

  @Nested
  class Listing {

    @Test
    void offers_what_the_server_offers() {
      server.offer(
          Tool.builder("greet", NAMED).description("Says hello.").build(), _ -> said("hello"));
      server.offer(Tool.builder("leave", NAMED).title("Says goodbye.").build(), _ -> said("bye"));
      server.offer(Tool.builder("wait", NAMED).description(" ").build(), _ -> said("..."));
      var descriptors = tools().descriptors();
      assertThat(descriptors)
          .extracting(ToolDescriptor::name, ToolDescriptor::description)
          .containsExactly(
              tuple("greet", "Says hello."),
              tuple("leave", "Says goodbye."),
              tuple("wait", "wait"));
      assertThat(descriptors)
          .extracting(ToolDescriptor::arguments)
          .allSatisfy(schema -> assertThat(read(schema)).isEqualTo(NAMED));
    }

    private static Object read(Schema schema) throws IOException {
      return McpJsonDefaults.getMapper().readValue(schema.json(), Map.class);
    }

    @Test
    void passes_on_the_shape_of_a_result_if_the_server_tells_it() throws IOException {
      server.offer(Tool.builder("greet", NAMED).outputSchema(NAMED).build(), _ -> said("hello"));
      server.offer(Tool.builder("leave", NAMED).build(), _ -> said("bye"));
      var descriptors = tools().descriptors();
      assertThat(read(descriptors.getFirst().output().orElseThrow())).isEqualTo(NAMED);
      assertThat(descriptors.getLast().output()).isEmpty();
    }

    @Test
    void follows_every_page() {
      for (var name : List.of("a", "b", "c", "d", "e")) {
        server.offer(Tool.builder(name, NAMED).build(), _ -> said(name));
      }
      assertThat(McpToolSource.of(client()).tools())
          .extracting(tool -> tool.descriptor().name())
          .containsExactly("a", "b", "c", "d", "e");
    }

    @Test
    void asks_for_the_tools_every_time_however_long_the_server_says_they_last() {
      server.offer(GREETING, _ -> said("hello"));
      var source = McpToolSource.of(client());
      assertThat(source.tools()).hasSize(1);
      server.remove("greet");
      assertThat(source.tools()).isEmpty();
    }
  }

  @Nested
  class Calling {

    @Test
    void has_the_server_answer_a_call() {
      server.offer(GREETING, request -> said("Hello, " + request.arguments().get("name")));
      assertThat(tools().call(GREET)).isEqualTo(ToolResult.of(GREET, "Hello, Ada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[1]", "null"})
    void does_not_bother_the_server_with_arguments_that_are_no_object(String arguments) {
      server.offer(
          GREETING,
          _ -> {
            throw new McpException(ErrorCodes.INTERNAL_ERROR, "should not have been asked");
          });
      var call = new ToolCall("1", "greet", arguments);
      assertThat(tools().call(call))
          .isEqualTo(ToolResult.failed(call, "The arguments are not a JSON object."));
    }

    @Test
    void gives_the_reason_a_tool_gives_for_failing() {
      server.offer(
          GREETING,
          _ ->
              CallToolResult.builder()
                  .addContent(TextContent.builder("No such name.").build())
                  .isError(true)
                  .build());
      assertThat(tools().call(GREET)).isEqualTo(ToolResult.failed(GREET, "No such name."));
    }
  }

  @Nested
  class When_the_server_turns_a_call_down {

    @Test
    void because_it_no_longer_has_the_tool() {
      server.offer(GREETING, _ -> said("hello"));
      var tools = tools();
      server.remove("greet");
      assertThat(tools.call(GREET))
          .isEqualTo(
              ToolResult.failed(GREET, "The server turned the call down: Unknown tool: greet"));
    }

    @ParameterizedTest
    @ValueSource(
        ints = {
          ErrorCodes.PARSE_ERROR,
          ErrorCodes.INVALID_REQUEST,
          ErrorCodes.METHOD_NOT_FOUND,
          ErrorCodes.INVALID_PARAMS
        })
    void the_model_is_told(int code) {
      server.offer(
          GREETING,
          _ -> {
            throw new McpException(code, "not like that");
          });
      assertThat(tools().call(GREET))
          .isEqualTo(ToolResult.failed(GREET, "The server turned the call down: not like that"));
    }
  }

  @Nested
  class When_nobody_knows_what_was_done {

    @Test
    void does_not_hide_that_something_broke_on_the_server() {
      server.offer(
          GREETING,
          _ -> {
            throw new McpException(ErrorCodes.INTERNAL_ERROR, "lost the disk");
          });
      var tools = tools();
      assertThatThrownBy(() -> tools.call(GREET))
          .isInstanceOf(McpException.class)
          .hasMessageContaining("lost the disk");
    }

    @Test
    void does_not_hide_that_nobody_answered_in_time() {
      var never = new CountDownLatch(1);
      server.offer(GREETING, _ -> await(never));
      var impatient =
          McpClient.sync(server.transport()).roundTimeout(Duration.ofSeconds(2)).build();
      var tools = Toolbox.of(McpToolSource.of(impatient));
      assertThatThrownBy(() -> tools.call(GREET)).isInstanceOf(McpTimeoutException.class);
      never.countDown();
    }

    @Test
    void does_not_hide_that_the_answer_was_lost() {
      server.offer(
          GREETING,
          _ -> {
            server.hangUp();
            return said("unheard");
          });
      var tools = tools();
      assertThatThrownBy(() -> tools.call(GREET)).isInstanceOf(McpResponseLostException.class);
    }

    private CallToolOutcome await(CountDownLatch latch) {
      try {
        latch.await();
      } catch (InterruptedException _) {
        Thread.currentThread().interrupt();
      }
      return said("too late");
    }
  }

  @Nested
  class When_a_tool_asks_the_user_something {

    private static final ClientCapabilities ASKS =
        ClientCapabilities.builder()
            .elicitation(
                new ClientCapabilities.Elicitation(new ClientCapabilities.Elicitation.Form(), null))
            .build();

    private static final ElicitFormRequest WHO =
        ElicitFormRequest.builder("Who is there?", NAMED).build();

    private static McpSyncTool asking() {
      return McpSyncTool.of(
          GREETING, ASKS, (_, request) -> McpSyncResponse.result(answer(request)));
    }

    private static CallToolOutcome answer(CallToolRequest request) {
      if (request.inputResponses() == null) {
        return InputRequiredResult.builder().elicit("who", WHO).build();
      }
      return said("Hello");
    }

    @Test
    void the_application_answers_it_with_the_handler_it_gave_the_client() {
      server.offer(asking());
      var answering =
          McpClient.sync(server.transport())
              .formElicitation(_ -> ElicitResult.accept(Map.of("name", "Ada")))
              .build();
      assertThat(Toolbox.of(McpToolSource.of(answering)).call(GREET))
          .isEqualTo(ToolResult.of(GREET, "Hello"));
    }

    @Test
    void the_call_fails_when_the_server_requires_a_handler_the_client_has_not() {
      server.offer(asking());
      assertThat(tools().call(GREET))
          .isEqualTo(
              ToolResult.failed(GREET, COULD_NOT_ANSWER + "Missing required client capability"));
    }

    @Test
    void the_call_fails_when_the_server_asks_all_the_same() {
      var asked = McpClient.sync(new Insistent()).build();
      var result = Toolbox.of(McpToolSource.of(asked)).call(GREET);
      assertThat(result.failed()).isTrue();
      assertThat(result.content().toString())
          .contains(COULD_NOT_ANSWER, "No handler for input request 'who'");
    }
  }

  /**
   * A server that asks for input whether or not the client said it could give it, which the SDK's
   * own server will not do.
   */
  private static final class Insistent implements McpClientTransport {

    private static final Map<String, Object> LISTED =
        Map.of(
            "resultType",
            "complete",
            "tools",
            List.of(Map.of("name", "greet", "inputSchema", NAMED)),
            "ttlMs",
            0,
            "cacheScope",
            "private");

    private static final Map<String, Object> ASKED =
        Map.of(
            "resultType",
            "input_required",
            "inputRequests",
            Map.of(
                "who",
                Map.of(
                    "method",
                    "elicitation/create",
                    "params",
                    Map.of(
                        "mode", "form",
                        "message", "Who is there?",
                        "requestedSchema", NAMED))));

    @Override
    public Flux<JSONRPCMessage> exchange(McpTransportRequest request) {
      var result = "tools/list".equals(request.method()) ? LISTED : ASKED;
      return Flux.just(JSONRPCResponse.result(request.message().id(), result));
    }
  }
}
