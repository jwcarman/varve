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
package org.jwcarman.varve.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jwcarman.varve.openai.FakeOpenAi.respond;
import static org.jwcarman.varve.openai.FakeOpenAi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolChoice;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.spi.Rendering;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class OpenAiChatProviderTest {

  private static final Schema COUNT =
      new Schema(
          """
          {"type":"object","properties":{"count":{"type":"integer"}},\
          "required":["count"],"additionalProperties":false}\
          """);
  private static final ToolDescriptor READ = new ToolDescriptor("read", "Reads a document.", COUNT);
  private static final InferenceContext HOW_MANY =
      InferenceContext.of("Count things.", "How many?");
  private static final InferenceOptions OPTIONS = InferenceOptions.of("some-model");

  private static String whole(String message, String reason) {
    return """
    {"id":"x","object":"chat.completion","created":1,"model":"some-model-v2",
     "choices":[{"index":0,"message":%s,"finish_reason":"%s"}],
     "usage":{"prompt_tokens":100,"completion_tokens":7,"total_tokens":107,
              "prompt_tokens_details":{"cached_tokens":64}}}\
    """
        .formatted(message, reason);
  }

  private static String piece(String delta, String reason) {
    return """
    {"id":"x","object":"chat.completion.chunk","created":1,"model":"some-model-v2",\
    "choices":[{"index":0,"delta":%s,"finish_reason":%s}]}\
    """
        .formatted(delta, reason);
  }

  private static final String USED =
      """
      {"id":"x","object":"chat.completion.chunk","created":1,"model":"some-model-v2","choices":[],\
      "usage":{"prompt_tokens":100,"completion_tokens":7,"total_tokens":107,\
      "prompt_tokens_details":{"cached_tokens":64}}}\
      """;

  private static final Usage USAGE =
      new Usage(
          "some-model-v2",
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.empty(),
          OptionalInt.empty());

  private static final String TEN = "{\"role\":\"assistant\",\"content\":\"Ten.\"}";

  private static InferenceResult asked(FakeOpenAi.Reply reply) throws Exception {
    try (var vendor = new FakeOpenAi(reply)) {
      return OpenAiChatProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS);
    }
  }

  /** What the vendor was sent. */
  private static JsonNode sent(InferenceContext context) throws Exception {
    return sent(context, OPTIONS);
  }

  private static JsonNode sent(InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeOpenAi(it -> respond(it, 200, whole(TEN, "stop")))) {
      OpenAiChatProvider.of(it -> it.client(vendor.client)).infer(context, options);
      return vendor.received.getFirst();
    }
  }

  private static List<String> messages(JsonNode body) {
    return StreamSupport.stream(body.get("messages").spliterator(), false)
        .map(it -> it.get("role").asText() + ": " + it.path("content").asText())
        .toList();
  }

  /** Remembers everything it hears. */
  private static final class Page implements InferenceNarrator {
    private final List<String> heard = new ArrayList<>();

    @Override
    public void text(String piece) {
      heard.add(piece);
    }

    @Override
    public void thinking(String piece) {
      heard.add("(" + piece + ")");
    }
  }

  @Nested
  class Listening {

    @Test
    void changes_how_it_is_asked_but_not_what_comes_back() throws Exception {
      var page = new Page();
      var requests = new AtomicInteger();
      try (var vendor =
          new FakeOpenAi(exchange -> {
            if (requests.incrementAndGet() == 2) {
              stream(
                  exchange,
                  piece("{\"role\":\"assistant\",\"reasoning_content\":\"hmm\"}", "null"),
                  piece("{\"content\":\"Te\"}", "null"),
                  piece("{\"content\":\"n.\"}", "null"),
                  piece("{}", "\"stop\""),
                  USED,
                  "[DONE]");
            } else {
              respond(exchange, 200, whole(TEN, "stop"));
            }
          })) {
        var provider = OpenAiChatProvider.of(it -> it.client(vendor.client));
        assertThat(provider.infer(HOW_MANY, OPTIONS))
            .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
        assertThat(provider.infer(HOW_MANY, OPTIONS, page))
            .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
        assertThat(vendor.received.getFirst().has("stream")).isFalse();
        assertThat(vendor.received.getLast().get("stream").asBoolean()).isTrue();
      }
      assertThat(page.heard).containsExactly("(hmm)", "Te", "n.");
    }

    @Test
    void puts_a_tool_call_back_together() throws Exception {
      String first =
          """
          {"role":"assistant","content":"Let me look.","tool_calls":[{"index":0,"id":"c1",\
          "type":"function","function":{"name":"read","arguments":"{\\"cou"}}]}\
          """;
      String rest =
          """
          {"tool_calls":[{"index":0,"function":{"arguments":"nt\\":1}"}}]}\
          """;
      try (var vendor =
          new FakeOpenAi(it ->
              stream(
                  it,
                  piece(first, "null"),
                  piece(rest, "null"),
                  piece("{}", "\"tool_calls\""),
                  USED,
                  "[DONE]"))) {
        assertThat(
                OpenAiChatProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isEqualTo(
                new ToolCalls(
                    List.of(
                        new Commentary("Let me look."),
                        new ToolCall("c1", "read", "{\"count\":1}")),
                    USAGE));
      }
    }

    @Test
    void does_not_take_half_an_answer_for_a_whole_one() throws Exception {
      try (var vendor = new FakeOpenAi(it -> stream(it, piece("{\"content\":\"Te\"}", "null")))) {
        assertThat(
                OpenAiChatProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isInstanceOfSatisfying(
                Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
      }
    }

    @Test
    void counts_usage_that_comes_with_the_last_words() throws Exception {
      String last =
          piece("{\"content\":\"Ten.\"}", "\"stop\"")
              .replaceFirst(
                  "}$",
                  ",\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":7,"
                      + "\"total_tokens\":107,\"prompt_tokens_details\":{\"cached_tokens\":64}}}");
      try (var vendor = new FakeOpenAi(it -> stream(it, last, "[DONE]"))) {
        assertThat(
                OpenAiChatProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
      }
    }
  }

  @Nested
  class The_context {

    private final ToolCall call = new ToolCall("c1", "read", "{\"count\":1}");
    private final InferenceContext full =
        InferenceContext.of("Count things.", "And today?")
            .withSummaries(List.of(new Section("spring", "They sell chairs.")))
            .withHistory(
                List.of(
                    Turn.of("Who are you?")
                        .ended(new Result.Answered(List.of(new Text("A clerk.")))),
                    Turn.of("Something awful").ended(new Result.Refused()),
                    Turn.of("Still there?").ended(new Result.Failed())))
            .withState(List.of(new Section("person", "Ada likes teal.")))
            .withMemory(List.of(new Section("notes", "Ten yesterday.")))
            .withAmbient(List.of(new Section("clock", "Noon.")));

    @Test
    void is_sent_with_what_changes_least_first() throws Exception {
      assertThat(messages(sent(full)))
          .containsExactly(
              "system: Count things.",
              "user: <summary kind=\"spring\">\nThey sell chairs.\n</summary>",
              "user: Who are you?",
              "assistant: A clerk.",
              "user: Still there?",
              "system: The previous attempt to answer did not complete.",
              """
              user: <state kind="person">
              Ada likes teal.
              </state>

              <memory kind="notes">
              Ten yesterday.
              </memory>

              And today?

              <ambient kind="clock">
              Noon.
              </ambient>\
              """);
    }

    @Test
    void begins_the_same_from_one_call_of_a_turn_to_the_next() throws Exception {
      var one =
          full.with(new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, "10"))));
      var again = new ToolCall("c2", "read", "{}");
      var two =
          one.with(
                  new ToolCalls(List.of(new Commentary("Once more."), again), USAGE)
                      .with(List.of(ToolResult.failed(again, "no such document"))))
              .withAmbient(List.of(new Section("clock", "One.")));
      var before = messages(sent(one));
      var after = messages(sent(two));
      assertThat(before.getLast()).as("it is still noon, as it was told").isEqualTo("tool: 10");
      assertThat(before).startsWith(messages(sent(full)).toArray(String[]::new));
      assertThat(after)
          .startsWith(before.toArray(String[]::new))
          .endsWith(
              "tool: 10",
              "assistant: Once more.",
              "tool: Error: no such document",
              "user: <ambient kind=\"clock\">\nOne.\n</ambient>");
    }

    @Test
    void shows_the_model_its_own_calls_as_calls() throws Exception {
      var context =
          full.with(new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, "10"))));
      var asked = sent(context).get("messages").get(7);
      assertThat(asked.at("/tool_calls/0/id").asText()).isEqualTo("c1");
      assertThat(asked.at("/tool_calls/0/function/arguments").asText()).isEqualTo("{\"count\":1}");
    }
  }

  @Nested
  class Content {

    @Test
    void of_a_result_is_never_blank() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var done = new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, List.of())));
      assertThat(messages(sent(HOW_MANY.with(done)))).last().isEqualTo("tool: (nothing)");
    }

    @Test
    void of_a_turn_that_is_over_has_the_calls_it_made() throws Exception {
      var call = new ToolCall("c0", "read", "{}");
      var earlier =
          Turn.of("Who are you?")
              .with(new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, "Badge"))))
              .ended(new Result.Answered(List.of(new Text("A clerk."))));
      var body = sent(HOW_MANY.withHistory(List.of(earlier)));
      assertThat(messages(body))
          .containsExactly(
              "system: Count things.",
              "user: Who are you?",
              "assistant: ",
              "tool: Badge",
              "assistant: A clerk.",
              "user: How many?");
      assertThat(body.at("/messages/2/tool_calls/0/id").asText()).isEqualTo("c0");
    }

    private final Media picture = Media.of("image/png", new byte[] {1, 2, 3});
    private final Media paper =
        Media.of("application/pdf", new byte[] {4, 5, 6}).named("order.pdf");
    private final Media song = Media.of("audio/ogg", new byte[] {7, 8, 9}).named("song.ogg");

    @Test
    void that_is_not_words_goes_where_it_was_put() throws Exception {
      var context =
          HOW_MANY
              .withActiveTurn(
                  Turn.of(List.of(new Text("Compare"), picture, new Text("with"), paper, song)))
              .withState(List.of(new Section("person", "Ada.")))
              .withAmbient(List.of(new Section("clock", "Noon.")));
      var parts = sent(context).at("/messages/1/content");
      assertThat(parts).hasSize(7);
      assertThat(parts.at("/0/text").asText()).startsWith("<state");
      assertThat(parts.at("/1/text").asText()).isEqualTo("Compare");
      assertThat(parts.at("/2/image_url/url").asText()).isEqualTo("data:image/png;base64,AQID");
      assertThat(parts.at("/3/text").asText()).isEqualTo("with");
      assertThat(parts.at("/4/file/filename").asText()).isEqualTo("order.pdf");
      assertThat(parts.at("/4/file/file_data").asText())
          .isEqualTo("data:application/pdf;base64,BAUG");
      assertThat(parts.at("/5/text").asText())
          .isEqualTo("[song.ogg (audio/ogg) cannot be shown to you]");
      assertThat(parts.at("/6/text").asText()).startsWith("<ambient");
    }

    @Test
    void from_a_tool_that_cannot_be_sent_is_at_least_mentioned() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var context =
          HOW_MANY.with(
              new ToolCalls(List.of(call), USAGE)
                  .with(List.of(ToolResult.of(call, List.of(new Text("Here: "), picture)))));
      assertThat(messages(sent(context)))
          .endsWith("tool: Here: [something (image/png) cannot be shown to you]");
    }

    @Test
    void private_to_another_vendor_is_never_sent() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var secret = new VendorData("anthropic", "a private thought");
      var context =
          HOW_MANY
              .withHistory(
                  List.of(
                      Turn.of("Who?")
                          .ended(new Result.Answered(List.of(secret, new Text("Ada."))))))
              .with(
                  new ToolCalls(List.of(secret, new Commentary("Looking."), call), USAGE)
                      .with(List.of(ToolResult.of(call, "10"))));
      var body = sent(context);
      assertThat(body.toString()).doesNotContain("private thought");
      assertThat(messages(body))
          .containsExactly(
              "system: Count things.",
              "user: Who?",
              "assistant: Ada.",
              "user: How many?",
              "assistant: Looking.",
              "tool: 10");
    }
  }

  @Nested
  class What_it_may_do {

    @Test
    void is_described_to_it() throws Exception {
      var body = sent(HOW_MANY.withTools(List.of(READ)), OPTIONS.withMaxOutputTokens(50));
      assertThat(body.at("/tools/0/function/name").asText()).isEqualTo("read");
      assertThat(body.at("/tools/0/function/parameters/properties/count/type").asText())
          .isEqualTo("integer");
      assertThat(body.has("tool_choice")).isFalse();
      assertThat(body.get("max_completion_tokens").asInt()).isEqualTo(50);
    }

    @ParameterizedTest
    @CsvSource({"ANSWER, none", "REQUIRED, required"})
    void can_be_narrowed_without_hiding_the_tools(ToolChoice choice, String word) throws Exception {
      var body = sent(HOW_MANY.withTools(List.of(READ)), OPTIONS.withToolChoice(choice));
      assertThat(body.get("tool_choice").asText()).isEqualTo(word);
      assertThat(body.get("tools")).hasSize(1);
    }

    @Test
    void includes_answering_in_a_shape_the_vendor_enforces() throws Exception {
      var body = sent(HOW_MANY, OPTIONS.withAnswerSchema(COUNT));
      assertThat(body.at("/response_format/json_schema/strict").asBoolean()).isTrue();
      assertThat(body.at("/response_format/json_schema/schema/required/0").asText())
          .isEqualTo("count");
      assertThat(messages(body)).first().isEqualTo("system: Count things.");
    }

    @Nested
    class Or_in_one_it_is_only_told_of {

      private static final String FENCED =
          "{\"role\":\"assistant\",\"content\":\"```json\\n{\\\"count\\\":10}\\n```\"}";
      private static final Text BARE = new Text("{\"count\":10}");

      private final InferenceContext reading = HOW_MANY.withTools(List.of(READ));
      private final InferenceOptions counting = OPTIONS.withAnswerSchema(COUNT);

      private JsonNode told(InferenceContext context, InferenceOptions options) throws Exception {
        try (var vendor = new FakeOpenAi(it -> respond(it, 200, whole(TEN, "stop")))) {
          OpenAiChatProvider.of(it -> it.client(vendor.client).shapeInInstructions())
              .infer(context, options);
          return vendor.received.getFirst();
        }
      }

      @Test
      void at_the_beginning_and_again_at_the_very_end() throws Exception {
        var body = told(reading, counting);
        assertThat(body.has("response_format")).isFalse();
        assertThat(messages(body))
            .containsExactly(
                "system: Count things.\n\n" + Rendering.shape(COUNT),
                "user: How many?\n\n" + Rendering.SHAPE_REMINDER);
        assertThat(Rendering.shape(COUNT)).endsWith(COUNT.json());
      }

      @Test
      void after_what_a_tool_said() throws Exception {
        var call = new ToolCall("c1", "read", "{\"count\":1}");
        var exchange = new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, "10")));
        var body = told(reading.with(exchange), counting);
        assertThat(messages(body))
            .endsWith(
                "user: How many?", "assistant: ", "tool: 10", "user: " + Rendering.SHAPE_REMINDER);
      }

      @Test
      void but_not_if_there_are_no_tools_for_it_to_get_in_the_way_of() throws Exception {
        var body = told(HOW_MANY, counting);
        assertThat(body.has("response_format")).isTrue();
        assertThat(messages(body)).containsExactly("system: Count things.", "user: How many?");
      }

      @Test
      void and_not_if_no_shape_was_asked_for() throws Exception {
        assertThat(messages(told(reading, OPTIONS)))
            .containsExactly("system: Count things.", "user: How many?");
      }

      @ParameterizedTest
      @ValueSource(strings = {"stop", "length"})
      void and_a_code_block_around_it_is_taken_away(String reason) throws Exception {
        try (var vendor = new FakeOpenAi(it -> respond(it, 200, whole(FENCED, reason)))) {
          var stating = OpenAiChatProvider.of(it -> it.client(vendor.client).shapeInInstructions());
          assertThat(stating.infer(reading, counting))
              .isEqualTo(
                  reason.equals("stop")
                      ? new Answer(List.of(BARE), USAGE)
                      : new Truncated(List.of(BARE), USAGE));
          var enforcing = OpenAiChatProvider.of(it -> it.client(vendor.client));
          assertThat(enforcing.infer(reading, counting).toString()).contains("```json");
        }
      }

      @Test
      void but_whoever_listens_hears_one_in_any_other_answer() throws Exception {
        try (var vendor =
            new FakeOpenAi(it ->
                stream(
                    it,
                    piece("{\"content\":\"```json\"}", "null"),
                    piece("{}", "\"stop\""),
                    USED,
                    "[DONE]"))) {
          var page = new Page();
          OpenAiChatProvider.of(it -> it.client(vendor.client).shapeInInstructions())
              .infer(reading, OPTIONS, page);
          assertThat(page.heard).containsExactly("```json");
        }
      }

      @Test
      void also_for_whoever_listens() throws Exception {
        try (var vendor =
            new FakeOpenAi(it ->
                stream(
                    it,
                    piece("{\"content\":\"```json\\n{\\\"count\\\":\"}", "null"),
                    piece("{\"content\":\"10}\\n```\"}", "null"),
                    piece("{}", "\"stop\""),
                    USED,
                    "[DONE]"))) {
          var page = new Page();
          var provider =
              OpenAiChatProvider.of(it -> it.client(vendor.client).shapeInInstructions());
          assertThat(provider.infer(reading, counting, page))
              .isEqualTo(new Answer(List.of(BARE), USAGE));
          assertThat(page.heard).containsExactly("{\"count\":", "10}");
        }
      }
    }
  }

  @Nested
  class What_went_wrong {

    @ParameterizedTest
    @CsvSource({"400, PERMANENT", "401, PERMANENT", "429, TRANSIENT", "500, TRANSIENT"})
    void says_if_it_is_worth_trying_again_and_does_not_try(int status, Kind kind) throws Exception {
      try (var vendor =
          new FakeOpenAi(it -> respond(it, status, "{\"error\":{\"message\":\"no\"}}"))) {
        var provider = OpenAiChatProvider.of(it -> it.client(vendor.client));
        for (var result :
            List.of(
                provider.infer(HOW_MANY, OPTIONS), provider.infer(HOW_MANY, OPTIONS, new Page()))) {
          assertThat(result)
              .isInstanceOfSatisfying(Failure.class, it -> assertThat(it.kind()).isEqualTo(kind));
        }
        assertThat(vendor.received).hasSize(2);
      }
    }

    /** Groq's model does this, and Groq tells us in one of these ways. */
    @ParameterizedTest
    @ValueSource(
        strings = {
          "{\"error\":{\"message\":\"Failed to call a function.\",\"code\":\"tool_use_failed\"}}",
          "{\"error\":{\"message\":\"attempted to call tool 'json' which was not in request.tools\"}}"
        })
    void is_worth_trying_again_if_the_model_made_up_a_tool(String error) throws Exception {
      try (var refused = new FakeOpenAi(it -> respond(it, 400, error));
          var halfway = new FakeOpenAi(it -> stream(it, error))) {
        for (var result :
            List.of(
                OpenAiChatProvider.of(it -> it.client(refused.client)).infer(HOW_MANY, OPTIONS),
                OpenAiChatProvider.of(it -> it.client(halfway.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))) {
          assertThat(result)
              .isInstanceOfSatisfying(
                  Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.TRANSIENT));
        }
      }
    }

    @Test
    void is_unknown_when_nobody_answered() throws Exception {
      assertThat(asked(_ -> {}))
          .isInstanceOfSatisfying(
              Failure.class,
              it -> {
                assertThat(it.kind()).isEqualTo(Kind.UNKNOWN);
                assertThat(it.reason()).as("says why").contains("Request failed: ");
              });
    }

    @Test
    void tells_running_out_of_room_from_being_done() throws Exception {
      assertThat(asked(it -> respond(it, 200, whole(TEN, "length"))))
          .isEqualTo(new Truncated(List.of(new Text("Ten.")), USAGE));
      String cut =
          """
          {"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function",\
          "function":{"name":"read","arguments":"{}"}}]}\
          """;
      assertThat(asked(it -> respond(it, 200, whole(cut, "length"))))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.PERMANENT));
    }

    @Test
    void includes_saying_nothing_or_no() throws Exception {
      String nothing = "{\"role\":\"assistant\",\"content\":\"\"}";
      assertThat(asked(it -> respond(it, 200, whole(nothing, "stop")))).isInstanceOf(Failure.class);
      String no = "{\"role\":\"assistant\",\"content\":null,\"refusal\":\"I will not.\"}";
      assertThat(asked(it -> respond(it, 200, whole(no, "stop"))))
          .isEqualTo(new Refusal("I will not.", USAGE));
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "{\"role\":\"assistant\",\"content\":\"To make one, first\"}",
          "{\"role\":\"assistant\",\"content\":null}",
          """
          {"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"c1","type":"function",\
          "function":{"name":"read","arguments":"{}"}}]}\
          """
        })
    void includes_being_stopped_by_a_filter_however_far_it_got(String message) throws Exception {
      var refused = new Refusal("content_filter", USAGE);
      assertThat(asked(it -> respond(it, 200, whole(message, "content_filter"))))
          .isEqualTo(refused);
      try (var vendor =
          new FakeOpenAi(it -> stream(it, piece(message, "\"content_filter\""), USED, "[DONE]"))) {
        assertThat(
                OpenAiChatProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isEqualTo(refused);
      }
    }

    /** Azure's way of saying so before the model has seen it. */
    @Test
    void includes_a_question_that_a_filter_did_not_let_through() throws Exception {
      String body =
          """
          {"error":{"message":"Please modify your prompt.","type":null,"param":"prompt",\
          "code":"content_filter","status":400}}\
          """;
      assertThat(asked(it -> respond(it, 400, body)))
          .isInstanceOfSatisfying(
              Refusal.class,
              it -> assertThat(it.reason()).contains("modify your prompt").doesNotContain("null"));
    }

    @Test
    void is_not_a_count_that_was_never_given() throws Exception {
      String uncounted = whole(TEN, "stop").replaceFirst("(?s),\\s*\"usage\".*", "}");
      assertThat(asked(it -> respond(it, 200, uncounted)))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), Usage.unreported("some-model-v2")));
    }

    @Test
    void does_not_keep_a_caller_who_has_been_interrupted() throws Exception {
      var asked = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var result = new AtomicReference<InferenceResult>();
      try (var vendor =
          new FakeOpenAi(_ -> {
            asked.countDown();
            try {
              release.await();
            } catch (InterruptedException _) {
              Thread.currentThread().interrupt();
            }
          })) {
        var provider = OpenAiChatProvider.of(it -> it.client(vendor.client));
        var caller = Thread.ofVirtual().start(() -> result.set(provider.infer(HOW_MANY, OPTIONS)));
        asked.await();
        caller.interrupt();
        boolean gone = caller.join(Duration.ofSeconds(5));
        release.countDown();
        assertThat(gone).isTrue();
        assertThat(result.get())
            .isInstanceOfSatisfying(
                Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
      }
    }
  }

  /** Mistral's sends what the model thought together with what it said, in a list. */
  @Nested
  class A_server_that_sends_parts {

    private static final String THINKING =
        "{\"type\":\"thinking\",\"thinking\":[{\"type\":\"text\",\"text\":\"%s\"}]}";

    private static String parts(String... parts) {
      return "{\"role\":\"assistant\",\"content\":[" + String.join(",", parts) + "]}";
    }

    private static final String SAYS = "{\"type\":\"text\",\"text\":\"%s\"}";

    /** Nobody knows these, or they are not what they should be. */
    private static final String[] STRANGE = {
      "{\"type\":\"reference\",\"reference_ids\":[1],\"text\":\"no\"}",
      "{\"type\":\"thinking\",\"thinking\":\"no\"}",
      "{\"type\":\"text\"}",
      "{}",
      "\"no\""
    };

    private static InferenceResult heard(Page page, String... events) throws Exception {
      try (var vendor = new FakeOpenAi(it -> stream(it, events))) {
        return OpenAiChatProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS, page);
      }
    }

    @Test
    void is_understood_whole() throws Exception {
      String message = parts(THINKING.formatted("hmm"), SAYS.formatted("Te"), SAYS.formatted("n."));
      assertThat(asked(it -> respond(it, 200, whole(message, "stop"))))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
    }

    @Test
    void may_send_parts_that_nobody_knows() throws Exception {
      String message = parts(String.join(",", STRANGE), SAYS.formatted("Ten."));
      assertThat(asked(it -> respond(it, 200, whole(message, "stop"))))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
    }

    @Test
    void is_understood_as_it_goes_from_parts_to_words() throws Exception {
      var page = new Page();
      var result =
          heard(
              page,
              piece(parts(THINKING.formatted("h")), "null"),
              piece(parts(THINKING.formatted("mm")), "null"),
              piece(parts(THINKING.formatted(""), SAYS.formatted("Te")), "null"),
              piece("{\"content\":\"n.\"}", "null"),
              piece("{}", "\"stop\""),
              USED,
              "[DONE]");
      assertThat(result).isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
      assertThat(page.heard).containsExactly("(h)", "(mm)", "Te", "n.");
    }

    @Test
    void may_think_before_it_calls_a_tool() throws Exception {
      var page = new Page();
      var result =
          heard(
              page,
              piece(parts(THINKING.formatted("hmm")), "null"),
              piece(
                  "{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"type\":\"function\",\"function\":"
                      + "{\"name\":\"read\",\"arguments\":\"{}\"}}]}",
                  "\"tool_calls\""),
              USED,
              "[DONE]");
      assertThat(result).isEqualTo(new ToolCalls(List.of(new ToolCall("c1", "read", "{}")), USAGE));
      assertThat(page.heard).containsExactly("(hmm)");
    }
  }

  @Nested
  class A_careless_server {

    private static final String CALLS =
        """
        {"role":"assistant","content":null,"tool_calls":[\
        {%s"type":"function","function":{"name":"read","arguments":"{}"}},\
        {%s"type":"function","function":{"name":"read","arguments":"{}"}}]}\
        """;

    @ParameterizedTest
    @ValueSource(strings = {"", "\"id\":\"\",", "\"id\":null,"})
    void may_leave_out_the_ids_of_its_calls(String id) throws Exception {
      var result = asked(it -> respond(it, 200, whole(CALLS.formatted(id, id), "tool_calls")));
      assertThat(result)
          .isInstanceOfSatisfying(
              ToolCalls.class,
              it ->
                  assertThat(it.calls())
                      .hasSize(2)
                      .extracting(ToolCall::id)
                      .doesNotHaveDuplicates()
                      .allSatisfy(made -> assertThat(made).isNotBlank()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"id\":\"\","})
    void may_leave_them_out_while_we_listen_too(String id) throws Exception {
      String call =
          """
          {"role":"assistant","tool_calls":[{"index":0,%s"type":"function",\
          "function":{"name":"read","arguments":"{}"}}]}\
          """
              .formatted(id);
      try (var vendor =
          new FakeOpenAi(it ->
              stream(it, piece(call, "null"), piece("{}", "\"tool_calls\""), USED, "[DONE]"))) {
        var result =
            OpenAiChatProvider.of(it -> it.client(vendor.client))
                .infer(HOW_MANY, OPTIONS, new Page());
        assertThat(result)
            .isInstanceOfSatisfying(
                ToolCalls.class, it -> assertThat(it.calls().getFirst().id()).isNotBlank());
      }
    }

    @Test
    void cannot_give_two_calls_the_same_id() throws Exception {
      String same = CALLS.formatted("\"id\":\"c1\",", "\"id\":\"c1\",");
      assertThat(asked(it -> respond(it, 200, whole(same, "tool_calls"))))
          .isInstanceOfSatisfying(
              Failure.class,
              it -> {
                assertThat(it.kind()).isEqualTo(Kind.TRANSIENT);
                assertThat(it.reason()).isEqualTo("it gave two calls the same id");
              });
    }

    @Test
    void cannot_leave_out_which_tool() throws Exception {
      String nameless = CALLS.formatted("", "").replace("\"name\":\"read\"", "\"name\":\"\"");
      assertThat(asked(it -> respond(it, 200, whole(nameless, "tool_calls"))))
          .isInstanceOfSatisfying(
              Failure.class,
              it -> {
                assertThat(it.kind()).isEqualTo(Kind.TRANSIENT);
                assertThat(it.usage()).isEqualTo(USAGE);
              });
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999", "-1"})
    void may_miscount_without_costing_us_the_answer(String count) throws Exception {
      String body =
          whole(TEN, "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":" + count);
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(Answer.class, it -> assertThat(it.usage().output()).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>Bad Gateway</html>", "{}", ""})
    void a_reply_that_makes_no_sense_does_not_say_the_model_never_answered(String body)
        throws Exception {
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }
  }
}
