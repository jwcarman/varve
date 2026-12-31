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
package org.jwcarman.varve.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.jwcarman.varve.gemini.FakeGemini.respond;
import static org.jwcarman.varve.gemini.FakeGemini.stream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.genai.Client;
import com.google.genai.gaos.utils.JSON;
import com.google.genai.types.HttpOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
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
import org.jwcarman.varve.Exchange;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolChoice;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.spi.Rendering;
import org.slf4j.LoggerFactory;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class GeminiProviderTest {

  private static final InferenceContext HOW_MANY =
      InferenceContext.of("Count things.", "How many?");
  private static final InferenceOptions OPTIONS = InferenceOptions.of("some-model");
  private static final ToolDescriptor READ =
      new ToolDescriptor(
          "read",
          "Reads a document.",
          new Schema(
              """
              {"type":"object","properties":{"name":{"$ref":"#/$defs/name"}},"required":["name"],\
              "$defs":{"name":{"type":"string"}}}\
              """));

  /** Words and thoughts are counted apart, and what came from a cache is part of the input. */
  private static final String USED =
      """
      {"total_input_tokens":100,"total_cached_tokens":64,"total_output_tokens":2,\
      "total_thought_tokens":5,"total_tool_use_tokens":0,"total_tokens":107}\
      """;

  private static final Usage USAGE =
      new Usage(
          "some-model-v2",
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.empty(),
          OptionalInt.of(5));

  private static final String THOUGHT = "{\"type\":\"thought\",\"signature\":\"c2lnbmVk\"}";
  private static final String CALL =
      "{\"type\":\"function_call\",\"id\":\"c1\",\"name\":\"read\",\"arguments\":{\"name\":\"order\"}}";
  private static final VendorData SIGNED = new VendorData("gcp.gemini", THOUGHT);

  private static String text(String text) {
    return "{\"type\":\"model_output\",\"content\":[{\"type\":\"text\",\"text\":\"%s\"}]}"
        .formatted(text);
  }

  private static String thought(String text) {
    return """
    {"type":"thought","signature":"c2lnbmVk","summary":[{"type":"text","text":"%s"}]}\
    """
        .formatted(text);
  }

  private static String reply(String status, String... steps) {
    return """
    {"id":"v1_x","object":"interaction","status":"%s","created":"2026-12-29T00:00:00Z",\
    "updated":"2026-12-29T00:00:00Z","model":"some-model-v2","steps":[%s],"usage":%s}\
    """
        .formatted(status, String.join(",", steps), USED);
  }

  /** Without an id, as Google sends it when it was told not to keep anything. */
  private static final String CREATED =
      """
      {"interaction":{"object":"interaction","model":"some-model-v2"},\
      "event_type":"interaction.created"}\
      """;

  private static String start(int index, String step) {
    return "{\"index\":%d,\"step\":%s,\"event_type\":\"step.start\"}".formatted(index, step);
  }

  private static String delta(int index, String delta) {
    return "{\"index\":%d,\"delta\":%s,\"event_type\":\"step.delta\"}".formatted(index, delta);
  }

  private static String more(int index, String text) {
    return delta(index, "{\"type\":\"text\",\"text\":\"%s\"}".formatted(text));
  }

  private static String stop(int index) {
    return "{\"index\":%d,\"event_type\":\"step.stop\"}".formatted(index);
  }

  private static String completed(String status) {
    return """
    {"interaction":{"status":"%s","usage":%s,"created":"2026-12-30T21:49:40Z",\
    "updated":"2026-12-30T21:49:40Z","service_tier":"standard","object":"interaction",\
    "model":"some-model-v2"},"event_type":"interaction.completed"}\
    """
        .formatted(status, USED);
  }

  private static String wrong(String code) {
    return "{\"error\":{\"code\":\"%s\",\"message\":\"why\"},\"event_type\":\"error\"}"
        .formatted(code);
  }

  private static InferenceResult asked(FakeGemini.Reply reply) throws Exception {
    try (var vendor = new FakeGemini(reply)) {
      return vendor.provider().infer(HOW_MANY, OPTIONS);
    }
  }

  private static InferenceResult heard(InferenceNarrator narrator, String... pieces)
      throws Exception {
    try (var vendor = new FakeGemini(it -> stream(it, pieces))) {
      return vendor.provider().infer(HOW_MANY, OPTIONS, narrator);
    }
  }

  private static JsonNode sent(InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeGemini(it -> respond(it, 200, reply("completed", text("Ten."))))) {
      vendor.provider().infer(context, options);
      return vendor.received.getFirst();
    }
  }

  private static JsonNode sent(InferenceContext context) throws Exception {
    return sent(context, OPTIONS);
  }

  /** Who said what, briefly. */
  private static List<String> steps(JsonNode body) {
    return each(body.get("input")).map(GeminiProviderTest::brief).toList();
  }

  private static Stream<JsonNode> each(JsonNode array) {
    return StreamSupport.stream(array.spliterator(), false);
  }

  private static String brief(JsonNode step) {
    return switch (step.get("type").asText()) {
      case "user_input" -> "user: " + contents(step.get("content"));
      case "model_output" -> "model: " + contents(step.get("content"));
      case "thought" -> "thought: " + step.get("signature").asText();
      case "function_call" ->
          "call: %s %s".formatted(step.get("id").asText(), step.get("name").asText());
      case "function_result" ->
          "result: %s %s%s %s"
              .formatted(
                  step.get("call_id").asText(),
                  step.get("name").asText(),
                  step.path("is_error").asBoolean() ? " failed" : "",
                  contents(step.get("result")));
      default -> step.toString();
    };
  }

  private static String contents(JsonNode content) {
    return String.join(
        " | ",
        each(content)
            .map(it -> it.has("text") ? it.get("text").asText() : it.get("mime_type").asText())
            .toList());
  }

  private static Exchange exchange(String id, String result) {
    var call = new ToolCall(id, "read", "{}");
    return new Exchange(List.of(SIGNED, call), List.of(ToolResult.of(call, result)), List.of());
  }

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

    private static final String WORDS = start(1, "{\"type\":\"model_output\"}");

    @Test
    void changes_how_it_is_asked_but_not_what_comes_back() throws Exception {
      var page = new Page();
      var expected =
          asked(it -> respond(it, 200, reply("completed", thought("hmm"), text("Ten."))));
      try (var vendor =
          new FakeGemini(it ->
              stream(
                  it,
                  CREATED,
                  start(0, "{\"type\":\"thought\",\"signature\":\"\"}"),
                  delta(
                      0,
                      "{\"type\":\"thought_summary\",\"content\":{\"type\":\"text\",\"text\":\"h\"}}"),
                  delta(
                      0,
                      "{\"type\":\"thought_summary\",\"content\":{\"type\":\"text\",\"text\":\"mm\"}}"),
                  delta(0, "{\"type\":\"thought_signature\",\"signature\":\"c2lnbmVk\"}"),
                  stop(0),
                  WORDS,
                  more(1, "Te"),
                  "{\"event_type\":\"something.new\"}",
                  more(1, "n."),
                  stop(1),
                  completed("completed"),
                  "[DONE]"))) {
        assertThat(vendor.provider().infer(HOW_MANY, OPTIONS, page)).isEqualTo(expected);
        assertThat(vendor.received.getFirst().get("stream").asBoolean()).isTrue();
      }
      assertThat(page.heard).containsExactly("(h)", "(mm)", "Te", "n.");
      assertThat(expected)
          .isInstanceOfSatisfying(
              Answer.class,
              it -> {
                assertThat(it.text()).isEqualTo("Ten.");
                assertThat(it.usage()).isEqualTo(USAGE);
              });
    }

    @Test
    void ends_the_same_way_if_what_was_said_has_an_id() throws Exception {
      var created =
          """
          {"interaction":{"id":"v1_x","status":"in_progress","object":"interaction",\
          "model":"some-model-v2"},"event_type":"interaction.created"}\
          """;
      var end =
          """
          {"interaction":{"id":"v1_x","status":"completed","usage":%s},\
          "event_type":"interaction.completed"}\
          """
              .formatted(USED);
      assertThat(heard(new Page(), created, WORDS, more(1, "Ten."), end))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
    }

    @Test
    void may_only_hear_at_the_end_which_model_it_was() throws Exception {
      assertThat(heard(new Page(), WORDS, more(1, "Ten."), completed("completed")))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "{\"event_type\":\"interaction.completed\"}",
          "{\"interaction\":{},\"event_type\":\"interaction.completed\"}",
          "{\"interaction\":{\"status\":\"completed\"},\"event_type\":\"something.new\"}",
          "not JSON"
        })
    void has_not_ended_if_nothing_says_how(String piece) throws Exception {
      assertThat(heard(new Page(), CREATED, WORDS, more(1, "Ten."), piece))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.reason()).contains("connection ended"));
    }

    @Test
    void hears_what_a_step_already_has_when_it_begins() throws Exception {
      var page = new Page();
      var result =
          heard(
              page,
              CREATED,
              start(0, thought("hmm")),
              start(1, text("Te")),
              more(1, "n."),
              completed("completed"));
      assertThat(page.heard).containsExactly("(hmm)", "Te", "n.");
      assertThat(result)
          .isEqualTo(
              asked(it -> respond(it, 200, reply("completed", thought("hmm"), text("Ten.")))));
    }

    @Test
    void puts_the_calls_together_too() throws Exception {
      String begun = CALL.replace("{\"name\":\"order\"}", "{}");
      assertThat(
              heard(
                  new Page(),
                  CREATED,
                  start(0, THOUGHT),
                  start(1, begun),
                  start(2, begun.replace("c1", "c2")),
                  delta(1, "{\"type\":\"arguments_delta\",\"arguments\":\"{\\\"name\\\": \"}"),
                  delta(1, "{\"type\":\"arguments_delta\",\"arguments\":\"\\\"order\\\"}\"}"),
                  completed("requires_action")))
          .isEqualTo(
              asked(it ->
                  respond(
                      it,
                      200,
                      reply("requires_action", THOUGHT, CALL, begun.replace("c1", "c2")))));
    }

    @Test
    void half_an_answer_is_none() throws Exception {
      assertThat(heard(new Page(), CREATED, WORDS, more(1, "Te")))
          .isEqualTo(
              new Failure(
                  Kind.UNKNOWN,
                  "the connection ended before the answer did",
                  Usage.unreported("some-model-v2")));
    }

    @ParameterizedTest
    @CsvSource({
      "service_unavailable, TRANSIENT",
      "rate_limit_exceeded, TRANSIENT",
      "malformed_function_call, TRANSIENT",
      "gateway_timeout, TRANSIENT",
      "invalid_request, PERMANENT",
      "something_new, UNKNOWN"
    })
    void may_end_with_an_error(String code, Kind kind) throws Exception {
      assertThat(heard(new Page(), CREATED, WORDS, more(1, "Te"), wrong(code)))
          .isEqualTo(new Failure(kind, code + ": why", Usage.unreported("some-model-v2")));
    }

    @Test
    void may_end_with_a_refusal() throws Exception {
      assertThat(heard(new Page(), CREATED, WORDS, more(1, "Te"), wrong("safety")))
          .isEqualTo(new Refusal("safety: why", Usage.unreported("some-model-v2")));
    }

    @Test
    void does_not_hide_a_mistake_of_whoever_listens() {
      var clumsy =
          new InferenceNarrator() {
            @Override
            public void text(String piece) {
              throw new IllegalArgumentException("mine");
            }
          };
      assertThatThrownBy(() -> heard(clumsy, WORDS, more(1, "Ten."), completed("completed")))
          .hasMessage("mine");
    }
  }

  @Nested
  class The_context {

    private final InferenceContext full =
        InferenceContext.of("Count things.", "And today?")
            .withTools(List.of(READ))
            .withSummaries(List.of(new Section("spring", "They sell chairs.")))
            .withHistory(
                List.of(
                    Turn.of("Something awful").ended(new Result.Refused()),
                    Turn.of("Still there?").ended(new Result.Failed()),
                    Turn.of("Who are you?")
                        .with(exchange("c0", "a badge"))
                        .ended(new Result.Answered(List.of(SIGNED, new Text("A clerk."))))))
            .withState(List.of(new Section("person", "Ada.")))
            .withMemory(List.of(new Section("notes", "Ten yesterday.")))
            .withAmbient(clock("Noon."));

    private static final String KNOWN =
        """
        <state kind="person">
        Ada.
        </state>

        <memory kind="notes">
        Ten yesterday.
        </memory>\
        """;
    private static final String NOON = "<ambient kind=\"clock\">\nNoon.\n</ambient>";

    private static List<Section> clock(String time) {
      return List.of(new Section("clock", time));
    }

    @Test
    void is_sent_with_what_changes_least_first() throws Exception {
      var body = sent(full);
      assertThat(body.get("system_instruction").asText()).isEqualTo("Count things.");
      assertThat(steps(body))
          .containsExactly(
              "user: <summary kind=\"spring\">\nThey sell chairs.\n</summary>",
              "user: Still there?",
              "model: (The previous attempt to answer did not complete.)",
              "user: Who are you?",
              "thought: c2lnbmVk",
              "call: c0 read",
              "result: c0 read a badge",
              "thought: c2lnbmVk",
              "model: A clerk.",
              "user: " + KNOWN + " | And today? | " + NOON);
    }

    @Test
    void only_grows_at_its_end_from_one_call_of_a_turn_to_the_next() throws Exception {
      var one = full.with(exchange("c1", "10")).withAmbient(clock("One."));
      var two = one.with(exchange("c2", "11")).withAmbient(clock("One."));
      var three = two.with(exchange("c3", "12")).withAmbient(clock("Two."));
      var requests = new ArrayList<JsonNode>();
      for (var context : List.of(full, one, two, three)) {
        requests.add(sent(context));
      }
      for (int next = 1; next < requests.size(); next++) {
        var before = requests.get(next - 1);
        var after = requests.get(next);
        assertThat(after.get("system_instruction")).isEqualTo(before.get("system_instruction"));
        assertThat(after.get("tools")).isEqualTo(before.get("tools"));
        assertThat(each(after.get("input")).toList())
            .hasSizeGreaterThan(before.get("input").size())
            .startsWith(each(before.get("input")).toArray(JsonNode[]::new));
      }
      assertThat(steps(requests.getLast()))
          .as("only what is new is said, and never beside a result")
          .endsWith(
              "call: c1 read",
              "result: c1 read 10",
              "user: " + NOON.replace("Noon", "One"),
              "thought: c2lnbmVk",
              "call: c2 read",
              "result: c2 read 11",
              "thought: c2lnbmVk",
              "call: c3 read",
              "result: c3 read 12",
              "user: " + NOON.replace("Noon", "Two"));
    }

    @Test
    void still_shows_the_tools_to_a_model_that_must_answer() throws Exception {
      var usual = sent(full);
      var last = sent(full, OPTIONS.withToolChoice(ToolChoice.ANSWER));
      assertThat(usual.has("generation_config")).isFalse();
      assertThat(last.get("tools")).isEqualTo(usual.get("tools"));
      assertThat(last.at("/generation_config/tool_choice").asText()).isEqualTo("none");
      assertThat(
              sent(full, OPTIONS.withToolChoice(ToolChoice.REQUIRED))
                  .at("/generation_config/tool_choice")
                  .asText())
          .isEqualTo("any");
      assertThat(sent(HOW_MANY, OPTIONS.withToolChoice(ToolChoice.ANSWER)).has("generation_config"))
          .isFalse();
    }

    @Test
    void may_have_pictures_and_documents_from_either_side() throws Exception {
      var picture = Media.of("image/png", new byte[] {1});
      var order = Media.of("application/pdf", new byte[] {2}).named("order.pdf");
      var note = Media.of("text/plain", "Two are late.".getBytes(StandardCharsets.UTF_8));
      var sound = Media.of("audio/wav", new byte[] {3}).named("call.wav");
      var call = new ToolCall("c1", "read", "not json");
      var body =
          sent(
              HOW_MANY.withActiveTurn(
                  Turn.of(List.of(new Text("Count."), picture, order, note, sound))
                      .with(
                          new Exchange(
                              List.of(call),
                              List.of(
                                  new ToolResult(
                                      "c1",
                                      List.of(new Text("Torn."), order, note, picture, sound),
                                      true)),
                              List.of()))));
      assertThat(steps(body))
          .containsExactly(
              "user: Count. | image/png | application/pdf | Two are late."
                  + " | [call.wav (audio/wav) cannot be shown to you]",
              "call: c1 read",
              "result: c1 read failed Torn. | application/pdf | Two are late. | image/png"
                  + " | [call.wav (audio/wav) cannot be shown to you]");
      assertThat(body.at("/input/0/content/1").toString())
          .contains("\"type\":\"image\"", "\"data\":\"AQ==\"");
      assertThat(body.at("/input/2/result/1").toString())
          .contains("\"type\":\"document\"", "\"data\":\"Ag==\"");
      assertThat(body.at("/input/1/arguments").toString())
          .isEqualTo("{\"unreadable\":\"not json\"}");
    }

    @Test
    void says_so_when_a_document_is_too_big_to_send() throws Exception {
      var huge = Media.of("application/pdf", new byte[37_500_001]);
      assertThat(steps(sent(HOW_MANY.withActiveTurn(Turn.of(List.of(huge))))))
          .containsExactly("user: [something (application/pdf) cannot be shown to you]");
    }

    @Test
    void says_that_a_tool_found_nothing() throws Exception {
      assertThat(steps(sent(HOW_MANY.with(exchange("c1", " ")))))
          .endsWith("result: c1 read (nothing)");
    }

    @Test
    void keeps_words_and_calls_apart_and_in_order() throws Exception {
      var one = new ToolCall("c1", "read", "{}");
      var two = new ToolCall("c2", "read", "{}");
      assertThat(
              steps(
                  sent(
                      HOW_MANY.with(
                          new Exchange(
                              List.of(
                                  SIGNED,
                                  new Commentary("Looking."),
                                  new Commentary("Twice."),
                                  one,
                                  SIGNED,
                                  two),
                              List.of(ToolResult.of(one, "1"), ToolResult.of(two, "2")),
                              List.of())))))
          .containsExactly(
              "user: How many?",
              "thought: c2lnbmVk",
              "model: Looking. | Twice.",
              "call: c1 read",
              "thought: c2lnbmVk",
              "call: c2 read",
              "result: c1 read 1",
              "result: c2 read 2");
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "not json",
          "{}",
          "null",
          "{\"type\":\"something_new\"}",
          "{\"type\":\"model_output\",\"content\":[]}"
        })
    void has_room_for_nothing_that_gemini_did_not_think(String payload) throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var body =
          sent(
              HOW_MANY.with(
                  new Exchange(
                      List.of(
                          new VendorData("openai", SIGNED.payload()),
                          new VendorData("gcp.gemini", payload),
                          call),
                      List.of(ToolResult.of(call, "10")),
                      List.of())));
      assertThat(steps(body))
          .containsExactly("user: How many?", "call: c1 read", "result: c1 read 10");
    }
  }

  @Nested
  class Settings {

    @Test
    void are_not_sent_unless_somebody_set_them() throws Exception {
      assertThat(sent(HOW_MANY).properties())
          .extracting(Map.Entry::getKey)
          .containsExactlyInAnyOrder("model", "input", "system_instruction", "store", "stream");
      assertThat(sent(HOW_MANY).get("store").asBoolean()).as("Google keeps nothing").isFalse();
    }

    @Test
    void all_arrive() throws Exception {
      var body =
          sent(
              HOW_MANY,
              OPTIONS
                  .withMaxOutputTokens(5000)
                  .withAnswerSchema(
                      new Schema("{\"type\":\"object\",\"additionalProperties\":false}"))
                  .withProperty(GeminiProperties.THINKING_LEVEL, GeminiThinkingLevel.XHIGH)
                  .withProperty(GeminiProperties.THINKING_SUMMARIES, GeminiThinkingSummaries.AUTO)
                  .withProperty(GeminiProperties.SERVICE_TIER, GeminiServiceTier.FLEX));
      assertThat(body.get("generation_config").toString())
          .contains(
              "\"max_output_tokens\":5000",
              "\"thinking_level\":\"xhigh\"",
              "\"thinking_summaries\":\"auto\"");
      assertThat(body.at("/response_format/type").asText()).isEqualTo("text");
      assertThat(body.at("/response_format/mime_type").asText()).isEqualTo("application/json");
      assertThat(body.at("/response_format/schema").toString())
          .isEqualTo("{\"type\":\"object\",\"additionalProperties\":false}");
      assertThat(body.get("system_instruction").asText())
          .as("the shape is not told as well")
          .isEqualTo("Count things.");
      assertThat(body.get("service_tier").asText()).isEqualTo("flex");
    }

    @Test
    void say_which_tools_there_are() throws Exception {
      var read = sent(HOW_MANY.withTools(List.of(READ))).at("/tools/0");
      assertThat(read.get("type").asText()).isEqualTo("function");
      assertThat(read.get("name").asText()).isEqualTo("read");
      assertThat(read.get("description").asText()).isEqualTo("Reads a document.");
      assertThat(read.at("/parameters/$defs/name/type").asText()).isEqualTo("string");
    }

    @Test
    void that_make_no_sense_are_found_before_anybody_is_asked() throws Exception {
      try (var vendor = new FakeGemini(it -> respond(it, 500, "{}"))) {
        var provider = vendor.provider();
        var wrong = OPTIONS.withProperty("gemini.thinking_level", "extreme");
        assertThatThrownBy(() -> provider.validate(wrong)).hasMessageContaining("MINIMAL, LOW");
        assertThatThrownBy(() ->
                GeminiProvider.of(it ->
                    it.apiKey("none").baseUrl(vendor.url).property("openai.service_tier", "flex")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeminiProvider.of(_ -> {}))
            .isInstanceOf(IllegalStateException.class);
        assertThat(vendor.received).isEmpty();
      }
    }

    @Test
    void that_nobody_knows_are_mentioned_once_and_never_sent() throws Exception {
      var log = (Logger) LoggerFactory.getLogger(GeminiSettings.class);
      var heard = new ListAppender<ILoggingEvent>();
      heard.start();
      log.addAppender(heard);
      try (var vendor = new FakeGemini(it -> respond(it, 200, reply("completed", text("Ten."))))) {
        var provider =
            GeminiProvider.of(
                it -> it.apiKey("none").baseUrl(vendor.url).property("gemini.seed", "42"));
        var options =
            OPTIONS.withProperty("gemini.top_k", "3").withProperty("openai.service_tier", "no");
        provider.validate(options);
        provider.infer(HOW_MANY, options);
        provider.infer(HOW_MANY, options);
        assertThat(heard.list)
            .extracting(it -> it.getFormattedMessage().split(" ")[0])
            .containsExactly("gemini.seed", "gemini.top_k");
        assertThat(vendor.received.toString()).doesNotContain("42", "top_k", "service");
      } finally {
        log.detachAppender(heard);
      }
    }
  }

  /** With tools and an enforced shape, it often went on calling tools and never answered. */
  @Nested
  class The_shape_of_an_answer_when_there_are_tools {

    private static final InferenceOptions COUNTING =
        OPTIONS.withAnswerSchema(new Schema("{\"type\":\"object\"}"));
    private static final InferenceContext READING = HOW_MANY.withTools(List.of(READ));
    private static final String FENCED = "```json\\n{\\\"count\\\":10}\\n```";

    @Test
    void is_told_and_not_enforced() throws Exception {
      var body = sent(READING, COUNTING);
      assertThat(body.has("response_format")).isFalse();
      assertThat(body.get("system_instruction").asText())
          .startsWith("Count things.\n\n")
          .endsWith("{\"type\":\"object\"}");
      assertThat(steps(body)).containsExactly("user: How many? | " + Rendering.SHAPE_REMINDER);
    }

    @Test
    void is_brought_to_mind_only_at_the_very_end() throws Exception {
      var noon = List.of(new Section("clock", "Noon."));
      var body = sent(READING.withAmbient(noon).with(exchange("c1", "10")), COUNTING);
      var said = steps(body);
      assertThat(said).last().asString().endsWith(Rendering.SHAPE_REMINDER);
      assertThat(said.subList(0, said.size() - 1))
          .noneMatch(it -> it.contains(Rendering.SHAPE_REMINDER));
    }

    @Test
    void may_come_in_a_code_block_that_nobody_has_to_see() throws Exception {
      try (var vendor = new FakeGemini(it -> respond(it, 200, reply("completed", text(FENCED))))) {
        assertThat(vendor.provider().infer(READING, COUNTING))
            .isEqualTo(new Answer(List.of(new Text("{\"count\":10}")), USAGE));
        assertThat(vendor.provider().infer(READING, OPTIONS))
            .as("nobody asked for a shape")
            .isInstanceOfSatisfying(Answer.class, it -> assertThat(it.text()).startsWith("```"));
      }
    }

    @Test
    void nor_hear() throws Exception {
      var page = new Page();
      try (var vendor =
          new FakeGemini(it ->
              stream(
                  it,
                  CREATED,
                  start(0, "{\"type\":\"model_output\"}"),
                  more(0, "```json\\n{\\\"count\\\":"),
                  more(0, "10}\\n```"),
                  stop(0),
                  completed("completed"),
                  "[DONE]"))) {
        assertThat(vendor.provider().infer(READING, COUNTING, page))
            .isEqualTo(new Answer(List.of(new Text("{\"count\":10}")), USAGE));
      }
      assertThat(String.join("", page.heard)).isEqualTo("{\"count\":10}");
    }

    @Test
    void may_be_heard_with_a_code_block_if_nobody_asked_for_a_shape() throws Exception {
      var page = new Page();
      try (var vendor =
          new FakeGemini(it ->
              stream(
                  it,
                  CREATED,
                  start(0, "{\"type\":\"model_output\"}"),
                  more(0, "```json\\n10\\n```"),
                  stop(0),
                  completed("completed"),
                  "[DONE]"))) {
        vendor.provider().infer(READING, OPTIONS, page);
      }
      assertThat(page.heard).containsExactly("```json\n10\n```");
    }
  }

  @Nested
  class What_came_back {

    @Test
    void goes_back_just_as_it_came_when_it_asks_for_tools() throws Exception {
      var result =
          (ToolCalls)
              asked(it ->
                  respond(
                      it,
                      200,
                      reply(
                          "requires_action",
                          thought("hmm"),
                          text("Looking."),
                          CALL,
                          CALL.replace("c1", ""))));
      assertThat(result.usage()).isEqualTo(USAGE);
      assertThat(result.content())
          .hasSize(4)
          .contains(new Commentary("Looking."), new ToolCall("c1", "read", "{\"name\":\"order\"}"));
      String made = result.calls().getLast().id();
      assertThat(made).as("Gemini gave it none").isNotBlank();
      var next =
          sent(
              HOW_MANY.with(
                  result.with(
                      result.calls().stream().map(it -> ToolResult.of(it, "10")).toList())));
      assertThat(steps(next))
          .containsSubsequence(
              "thought: c2lnbmVk", "model: Looking.", "call: c1 read", "call: " + made + " read");
      assertThat(next.at("/input/1")).isEqualTo(JSON.getMapper().readTree(thought("hmm")));
    }

    @Test
    void goes_back_in_later_turns_as_well() throws Exception {
      var answer =
          (Answer) asked(it -> respond(it, 200, reply("completed", thought("hmm"), text("Ten."))));
      assertThat(
              steps(
                  sent(
                      HOW_MANY.withHistory(
                          List.of(Turn.of("Hi").ended(new Result.Answered(answer.content())))))))
          .containsExactly("user: Hi", "thought: c2lnbmVk", "model: Ten.", "user: How many?");
    }

    @ParameterizedTest
    @CsvSource({
      "completed, text, Answer, ",
      "incomplete, text, Truncated, ",
      "requires_continuation, text, Truncated, ",
      "incomplete, call, Failure, PERMANENT",
      "incomplete, thought, Failure, PERMANENT",
      "incomplete, nothing, Failure, PERMANENT",
      "completed, nothing, Failure, PERMANENT",
      "completed, thought, Failure, PERMANENT",
      "completed, call, ToolCalls, ",
      "failed, text, Failure, UNKNOWN",
      "cancelled, text, Failure, UNKNOWN",
      "in_progress, text, Failure, UNKNOWN",
      "something_new, call, Failure, UNKNOWN"
    })
    void is_only_an_answer_if_it_is_whole(String status, String what, String expected, Kind kind)
        throws Exception {
      String[] steps =
          switch (what) {
            case "text" -> new String[] {text("Ten.")};
            case "call" -> new String[] {CALL};
            case "thought" -> new String[] {thought("hmm")};
            default -> new String[] {};
          };
      var result = asked(it -> respond(it, 200, reply(status, steps)));
      assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
      assertThat(result.usage()).isEqualTo(USAGE);
      if (result instanceof Failure failure) {
        assertThat(failure.kind()).isEqualTo(kind);
      }
    }

    @Test
    void may_say_what_went_wrong_in_the_answer_itself() throws Exception {
      String failed =
          reply("failed")
              .replace(
                  "\"steps\"", "\"errors\":[{\"code\":\"safety\",\"message\":\"why\"}],\"steps\"");
      assertThat(asked(it -> respond(it, 200, failed)))
          .isEqualTo(new Refusal("safety: why", USAGE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"safety", "jailbreak", "prohibited_content", "content_blocked"})
    void may_be_a_refusal(String code) throws Exception {
      FakeGemini.Reply no = it -> respond(it, 400, wrong(code));
      assertThat(asked(no)).isInstanceOf(Refusal.class);
      try (var vendor = new FakeGemini(no)) {
        assertThat(vendor.provider().infer(HOW_MANY, OPTIONS, new Page()))
            .isInstanceOfSatisfying(Refusal.class, it -> assertThat(it.reason()).contains("why"));
      }
    }

    @ParameterizedTest
    @CsvSource({
      "429, TRANSIENT",
      "503, TRANSIENT",
      "500, TRANSIENT",
      "504, TRANSIENT",
      "400, PERMANENT",
      "403, PERMANENT"
    })
    void may_be_a_failure_and_is_not_asked_for_again(int status, Kind kind) throws Exception {
      String error = wrong("some_code");
      try (var vendor = new FakeGemini(it -> respond(it, status, error))) {
        var provider = vendor.provider();
        for (var result :
            List.of(
                provider.infer(HOW_MANY, OPTIONS), provider.infer(HOW_MANY, OPTIONS, new Page()))) {
          assertThat(result)
              .isInstanceOfSatisfying(
                  Failure.class,
                  it -> {
                    assertThat(it.kind()).isEqualTo(kind);
                    assertThat(it.reason()).contains("why");
                    assertThat(it.usage()).isEqualTo(Usage.unreported("some-model"));
                  });
        }
        assertThat(vendor.received).hasSize(2);
      }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void is_not_waited_for_longer_than_allowed(boolean trickling) throws Exception {
      var release = new CountDownLatch(1);
      try (var slow =
              new FakeGemini(it -> {
                try {
                  if (trickling) {
                    stream(it, start(0, text("Te")));
                    while (!release.await(50, TimeUnit.MILLISECONDS)) {
                      it.getResponseBody()
                          .write(
                              ("data: " + more(0, ".") + "\n\n").getBytes(StandardCharsets.UTF_8));
                      it.getResponseBody().flush();
                    }
                  } else {
                    release.await();
                  }
                } catch (InterruptedException _) {
                  Thread.currentThread().interrupt();
                }
              });
          var provider =
              GeminiProvider.of(
                  it -> it.apiKey("none").baseUrl(slow.url).timeout(Duration.ofMillis(300)))) {
        try {
          assertTimeoutPreemptively(
              Duration.ofSeconds(4),
              () ->
                  assertThat(provider.infer(HOW_MANY, OPTIONS, new Page()))
                      .isInstanceOfSatisfying(
                          Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN)));
          assertThat(slow.received).hasSize(1);
        } finally {
          release.countDown();
        }
      }
    }

    @Test
    void still_comes_through_a_client_that_somebody_else_made_and_we_were_told_to_close()
        throws Exception {
      try (var vendor = new FakeGemini(it -> respond(it, 200, reply("completed", text("Ten."))));
          var client =
              Client.builder()
                  .apiKey("none")
                  .vertexAI(false)
                  .httpOptions(HttpOptions.builder().baseUrl(vendor.url).build())
                  .build()) {
        GeminiProvider.of(it -> it.client(client)).close();
        assertThat(GeminiProvider.of(it -> it.client(client)).infer(HOW_MANY, OPTIONS))
            .isInstanceOf(Answer.class);
      }
    }
  }

  @Nested
  class A_reply_that_makes_no_sense {

    @ParameterizedTest
    @ValueSource(strings = {"<html>Bad Gateway</html>", "{}", "", "null", "{\"steps\":7}"})
    void does_not_say_the_model_never_answered(String body) throws Exception {
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>Bad Gateway</html>", "{}", ""})
    void does_not_say_so_either_when_it_was_listened_to(String piece) throws Exception {
      assertThat(heard(new Page(), piece))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "text/event-stream"})
    void may_not_even_be_json(String type) throws Exception {
      assertThat(
              asked(it -> {
                it.getResponseHeaders().add("Content-Type", type);
                it.sendResponseHeaders(200, 0);
              }))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }

    @Test
    void may_give_two_calls_the_same_id() throws Exception {
      assertThat(asked(it -> respond(it, 200, reply("requires_action", CALL, CALL))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it gave two calls the same id", USAGE));
    }

    @Test
    void may_call_a_tool_without_saying_which() throws Exception {
      assertThat(
              asked(it ->
                  respond(it, 200, reply("requires_action", CALL.replace("\"read\"", "\" \"")))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it called a tool without saying which", USAGE));
    }

    @Test
    void may_miscount_without_costing_us_the_answer() throws Exception {
      String body =
          reply("completed", text("Ten."))
              .replace("\"total_input_tokens\":100", "\"total_input_tokens\":-1");
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(
              Answer.class,
              it -> {
                assertThat(it.usage().input()).isEmpty();
                assertThat(it.usage().output()).hasValue(7);
              });
    }

    @Test
    void may_not_say_what_it_cost() throws Exception {
      String body = reply("completed", text("Ten.")).replace(",\"usage\":" + USED, "");
      assertThat(asked(it -> respond(it, 200, body)).usage())
          .isEqualTo(Usage.unreported("some-model-v2"));
    }
  }
}
