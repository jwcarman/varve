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
package org.jwcarman.varve.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.jwcarman.varve.anthropic.FakeAnthropic.respond;
import static org.jwcarman.varve.anthropic.FakeAnthropic.stream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.anthropic.client.AnthropicClient;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ThinkingBlock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.slf4j.LoggerFactory;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class AnthropicProviderTest {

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

  /** 20 that were new, 64 from a cache and 16 into one. */
  private static final String USED =
      """
      {"input_tokens":20,"cache_read_input_tokens":64,"cache_creation_input_tokens":16,\
      "output_tokens":7,"output_tokens_details":{"thinking_tokens":5}}\
      """;

  private static final Usage USAGE =
      new Usage(
          "some-model-v2",
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.of(16),
          OptionalInt.of(5));

  private static final String THOUGHT =
      "{\"type\":\"thinking\",\"thinking\":\"hmm\",\"signature\":\"signed\"}";
  private static final String TEN = text("Ten.");
  private static final String CALL =
      "{\"type\":\"tool_use\",\"id\":\"c1\",\"name\":\"read\",\"input\":{\"name\":\"order\"}}";
  private static final VendorData THOUGHTS = new VendorData("anthropic", THOUGHT);

  private static String text(String text) {
    return "{\"type\":\"text\",\"text\":\"%s\"}".formatted(text);
  }

  private static String message(String reason, String details, String... content) {
    return """
    {"id":"x","type":"message","role":"assistant","model":"some-model-v2","content":[%s],\
    "stop_reason":%s,"stop_sequence":null%s,"usage":%s}\
    """
        .formatted(
            String.join(",", content),
            reason == null ? "null" : "\"" + reason + "\"",
            details,
            USED);
  }

  private static InferenceResult asked(FakeAnthropic.Reply reply) throws Exception {
    try (var vendor = new FakeAnthropic(reply)) {
      return AnthropicProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS);
    }
  }

  private static JsonNode sent(InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeAnthropic(it -> respond(it, 200, message("end_turn", "", TEN)))) {
      AnthropicProvider.of(it -> it.client(vendor.client)).infer(context, options);
      return vendor.received.getFirst();
    }
  }

  private static JsonNode sent(InferenceContext context) throws Exception {
    return sent(context, OPTIONS);
  }

  /** Who said what, briefly. A star is where a marker is. */
  private static List<String> messages(JsonNode body) {
    return each(body.get("messages"))
        .map(message ->
            message.get("role").asText()
                + ": "
                + String.join(
                    " | ", each(message.get("content")).map(AnthropicProviderTest::brief).toList()))
        .toList();
  }

  private static Stream<JsonNode> each(JsonNode array) {
    return StreamSupport.stream(array.spliterator(), false);
  }

  private static String brief(JsonNode block) {
    String type = block.get("type").asText();
    String what =
        switch (type) {
          case "text" -> block.get("text").asText();
          case "tool_use" -> "call " + block.get("id").asText();
          case "tool_result" ->
              (block.path("is_error").asBoolean() ? "failed " : "result ")
                  + String.join("", block.path("content").findValuesAsText("text"));
          default -> type;
        };
    return block.has("cache_control") ? what + "*" : what;
  }

  private static Exchange exchange(String id, String result) {
    var call = new ToolCall(id, "read", "{}");
    return new Exchange(List.of(THOUGHTS, call), List.of(ToolResult.of(call, result)), List.of());
  }

  private static String dropped(String reason) {
    return """
    "input_transformations":[\
    {"type":"thinking_dropped","path":"messages.1.content.0","reason":"%1$s"},\
    {"type":"thinking_dropped","path":"messages.3.content.0","reason":"%1$s"}]\
    """
        .formatted(reason);
  }

  /** What was said about thoughts. */
  private static final class Warnings implements AutoCloseable {
    private final Logger log = (Logger) LoggerFactory.getLogger(Thoughts.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    Warnings() {
      appender.start();
      log.addAppender(appender);
    }

    List<String> heard() {
      return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Override
    public void close() {
      log.detachAppender(appender);
    }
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

    private static final String BEGIN =
        """
        {"type":"message_start","message":{"id":"x","type":"message","role":"assistant",\
        "model":"some-model-v2","content":[],"stop_reason":null,"stop_sequence":null,\
        "usage":{"input_tokens":20,"cache_read_input_tokens":64,"cache_creation_input_tokens":16,\
        "output_tokens":1}}}\
        """;

    private static String end(String reason) {
      return """
      {"type":"message_delta","delta":{"stop_reason":"%s","stop_sequence":null},\
      "usage":{"output_tokens":7,"output_tokens_details":{"thinking_tokens":5}}}\
      """
          .formatted(reason);
    }

    private static final String STOP = "{\"type\":\"message_stop\"}";

    private static String start(int index, String block) {
      return "{\"type\":\"content_block_start\",\"index\":%d,\"content_block\":%s}"
          .formatted(index, block);
    }

    private static String delta(int index, String type, String field, String value) {
      return ("{\"type\":\"content_block_delta\",\"index\":%d,"
              + "\"delta\":{\"type\":\"%s\",\"%s\":\"%s\"}}")
          .formatted(index, type, field, value);
    }

    private static String stop(int index) {
      return "{\"type\":\"content_block_stop\",\"index\":%d}".formatted(index);
    }

    @Test
    void changes_how_it_is_asked_but_not_what_comes_back() throws Exception {
      var expected = asked(it -> respond(it, 200, message("end_turn", "", THOUGHT, TEN)));
      var page = new Page();
      try (var vendor =
          new FakeAnthropic(it ->
              stream(
                  it,
                  BEGIN,
                  start(0, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}"),
                  delta(0, "thinking_delta", "thinking", "hmm"),
                  delta(0, "signature_delta", "signature", "signed"),
                  stop(0),
                  start(1, "{\"type\":\"text\",\"text\":\"\"}"),
                  delta(1, "text_delta", "text", "Te"),
                  delta(1, "text_delta", "text", "n."),
                  stop(1),
                  end("end_turn"),
                  STOP))) {
        assertThat(
                AnthropicProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS, page))
            .isEqualTo(expected)
            .isEqualTo(new Answer(List.of(THOUGHTS_AS_KEPT, new Text("Ten.")), USAGE));
        assertThat(vendor.received.getFirst().get("stream").asBoolean()).isTrue();
      }
      assertThat(page.heard).containsExactly("(hmm)", "Te", "n.");
    }

    @Test
    void does_not_need_a_thought_to_be_signed() throws Exception {
      try (var vendor =
          new FakeAnthropic(it ->
              stream(
                  it,
                  BEGIN,
                  start(0, "{\"type\":\"thinking\",\"thinking\":\"\"}"),
                  delta(0, "thinking_delta", "thinking", "hmm"),
                  stop(0),
                  start(1, "{\"type\":\"text\",\"text\":\"\"}"),
                  delta(1, "text_delta", "text", "Ten."),
                  stop(1),
                  end("end_turn"),
                  STOP))) {
        assertThat(
                AnthropicProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
      }
    }

    @Test
    void says_when_thoughts_were_dropped() throws Exception {
      String begin =
          BEGIN.replace(
              "\"stop_reason\":null", dropped("prefix_binding_mismatch") + ",\"stop_reason\":null");
      try (var warnings = new Warnings();
          var vendor = new FakeAnthropic(it -> stream(it, begin, end("end_turn"), STOP))) {
        AnthropicProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS, new Page());
        assertThat(warnings.heard()).singleElement().asString().contains("messages.1.content.0");
      }
    }

    @Test
    void puts_a_tool_call_back_together() throws Exception {
      try (var vendor =
          new FakeAnthropic(it ->
              stream(
                  it,
                  BEGIN,
                  start(0, "{\"type\":\"tool_use\",\"id\":\"c1\",\"name\":\"read\",\"input\":{}}"),
                  delta(0, "input_json_delta", "partial_json", "{\\\"name\\\":"),
                  delta(0, "input_json_delta", "partial_json", "\\\"order\\\"}"),
                  stop(0),
                  end("tool_use"),
                  STOP))) {
        assertThat(
                AnthropicProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isEqualTo(
                new ToolCalls(List.of(new ToolCall("c1", "read", "{\"name\":\"order\"}")), USAGE));
      }
    }

    @Test
    void knows_all_that_was_counted_even_if_the_very_end_is_missing() throws Exception {
      try (var vendor = new FakeAnthropic(it -> stream(it, BEGIN, end("end_turn")))) {
        assertThat(
                AnthropicProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isInstanceOfSatisfying(Failure.class, it -> assertThat(it.usage()).isEqualTo(USAGE));
      }
    }

    @ParameterizedTest
    @CsvSource({"overloaded_error, TRANSIENT", "invalid_request_error, PERMANENT", ", UNKNOWN"})
    void half_an_answer_is_none_but_what_it_cost_is_known(String error, Kind kind)
        throws Exception {
      try (var vendor =
          new FakeAnthropic(it -> {
            stream(
                it,
                BEGIN,
                start(0, "{\"type\":\"text\",\"text\":\"\"}"),
                delta(0, "text_delta", "text", "Te"),
                error == null
                    ? "{\"type\":\"ping\"}"
                    : "{\"type\":\"error\",\"error\":{\"type\":\"%s\",\"message\":\"why\"}}"
                        .formatted(error));
          })) {
        assertThat(
                AnthropicProvider.of(it -> it.client(vendor.client))
                    .infer(HOW_MANY, OPTIONS, new Page()))
            .isInstanceOfSatisfying(
                Failure.class,
                it -> {
                  assertThat(it.kind()).isEqualTo(kind);
                  assertThat(it.usage().model()).isEqualTo("some-model-v2");
                  assertThat(it.usage().input()).hasValue(100);
                  assertThat(it.usage().cacheRead()).hasValue(64);
                });
      }
    }
  }

  private static final VendorData THOUGHTS_AS_KEPT =
      new VendorData(
          "anthropic",
          Thoughts.written(
                  ContentBlock.ofThinking(
                      ThinkingBlock.builder().thinking("hmm").signature("signed").build()))
              .orElseThrow());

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
                        .ended(new Result.Answered(List.of(THOUGHTS, new Text("A clerk."))))))
            .withState(List.of(new Section("person", "Ada.")))
            .withMemory(List.of(new Section("notes", "Ten yesterday.")))
            .withAmbient(List.of(new Section("clock", "Noon.")));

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

    @Test
    void is_sent_with_what_changes_least_first_and_marked_where_it_stays_the_same()
        throws Exception {
      var body = sent(full);
      assertThat(body.at("/system/0/text").asText()).isEqualTo("Count things.");
      assertThat(body.at("/system/0/cache_control/type").asText()).isEqualTo("ephemeral");
      assertThat(messages(body))
          .containsExactly(
              "user: <summary kind=\"spring\">\nThey sell chairs.\n</summary>",
              "user: Still there?",
              "assistant: (The previous attempt to answer did not complete.)",
              "user: Who are you?",
              "assistant: call c0",
              "user: result a badge",
              "assistant: A clerk.*",
              "user: " + KNOWN + " | And today? | " + NOON + "*");
    }

    @Test
    void keeps_its_thoughts_for_as_long_as_the_turn_lasts() throws Exception {
      var one = List.of(new Section("clock", "One."));
      var body = sent(full.with(exchange("c1", "10")).with(exchange("c2", "11")).withAmbient(one));
      assertThat(messages(body))
          .endsWith(
              "assistant: A clerk.*",
              "user: " + KNOWN + " | And today? | " + NOON,
              "assistant: thinking | call c1",
              "user: result 10*",
              "assistant: thinking | call c2",
              "user: result 11 | " + NOON.replace("Noon", "One") + "*");
      assertThat(body.at("/messages/8/content/0").toString())
          .contains("\"thinking\":\"hmm\"", "\"signature\":\"signed\"");
      assertThat(body.toString().split("cache_control", -1)).as("four at most").hasSize(5);
    }

    /** A thought is thrown away if anything that came before it is not as it was. */
    @Test
    void only_grows_at_its_end_from_one_call_of_a_turn_to_the_next() throws Exception {
      var one = full.with(exchange("c1", "10")).withAmbient(clock("One."));
      var two = one.with(exchange("c2", "11")).withAmbient(clock("One."));
      var three = two.with(exchange("c3", "12")).withAmbient(clock("Two."));
      var requests = new ArrayList<JsonNode>();
      for (var context : List.of(full, one, two, three)) {
        requests.add(unmarked(sent(context)));
      }
      for (int next = 1; next < requests.size(); next++) {
        var before = requests.get(next - 1);
        var after = requests.get(next);
        assertThat(after.get("system")).isEqualTo(before.get("system"));
        assertThat(after.get("tools")).isEqualTo(before.get("tools"));
        assertThat(each(after.get("messages")).toList())
            .hasSizeGreaterThan(before.get("messages").size())
            .startsWith(each(before.get("messages")).toArray(JsonNode[]::new));
      }
      assertThat(messages(requests.getLast()))
          .as("only what is new is said")
          .endsWith(
              "user: result 10 | " + NOON.replace("Noon", "One"),
              "assistant: thinking | call c2",
              "user: result 11",
              "assistant: thinking | call c3",
              "user: result 12 | " + NOON.replace("Noon", "Two"));
    }

    private static List<Section> clock(String time) {
      return List.of(new Section("clock", time));
    }

    private static JsonNode unmarked(JsonNode body) {
      body.findParents("cache_control").forEach(it -> ((ObjectNode) it).remove("cache_control"));
      return body;
    }

    /** Everything before a marker, as one list. */
    private static List<List<JsonNode>> remembered(JsonNode body) {
      List<JsonNode> soFar = new ArrayList<>();
      body.path("tools").forEach(soFar::add);
      List<List<JsonNode>> remembered = new ArrayList<>();
      body.get("system").forEach(it -> see(it, "system", soFar, remembered));
      body.get("messages")
          .forEach(message ->
              message
                  .get("content")
                  .forEach(it -> see(it, message.get("role").asText(), soFar, remembered)));
      return remembered;
    }

    private static void see(
        JsonNode block, String role, List<JsonNode> soFar, List<List<JsonNode>> remembered) {
      var bare = ((ObjectNode) block.deepCopy()).put("role", role);
      boolean marked = bare.remove("cache_control") != null;
      soFar.add(bare);
      if (marked) {
        remembered.add(List.copyOf(soFar));
      }
    }

    @Test
    void begins_with_something_remembered_from_every_step_to_the_next_and_every_turn()
        throws Exception {
      var one = full.with(exchange("c1", "10"));
      var two = one.with(exchange("c2", "11")).withAmbient(List.of(new Section("clock", "One.")));
      var next =
          full.withHistory(
                  Stream.concat(
                          full.history().stream(),
                          Stream.of(
                              two.activeTurn()
                                  .ended(new Result.Answered(List.of(new Text("Eleven."))))))
                      .toList())
              .withActiveTurn(Turn.of("Thanks"))
              .withState(List.of(new Section("person", "Ada, who is happy.")));
      var requests =
          List.of(
              remembered(sent(full)),
              remembered(sent(one)),
              remembered(sent(two)),
              remembered(sent(next)));

      // A step can use all of the one before it.
      assertThat(requests.get(1)).contains(requests.get(0).getLast());
      assertThat(requests.get(2)).contains(requests.get(1).getLast());
      // A turn can use the history of the one before it, which is within what it asks to remember.
      var history = requests.get(2).get(1);
      assertThat(requests.get(3).getLast().subList(0, history.size())).isEqualTo(history);
      assertThat(history).hasSizeGreaterThan(5);
    }

    @ParameterizedTest
    @CsvSource({"FIVE_MINUTES, true, ", "ONE_HOUR, true, 1h", "DISABLED, false, "})
    void is_remembered_for_as_long_as_was_asked(AnthropicCacheTtl ttl, boolean marked, String sent)
        throws Exception {
      var system =
          sent(full, OPTIONS.withProperty(AnthropicProperties.CACHE_TTL, ttl)).at("/system/0");
      assertThat(system.has("cache_control")).isEqualTo(marked);
      assertThat(system.at("/cache_control/ttl").asText(null)).isEqualTo(sent);
    }

    @Test
    void shows_no_tools_to_a_model_that_must_answer() throws Exception {
      var body = sent(full, OPTIONS.withToolChoice(ToolChoice.ANSWER));
      assertThat(body.has("tools")).isFalse();
      assertThat(body.has("tool_choice")).isFalse();
      assertThat(body.toString()).doesNotContain("cache_control");
      assertThat(sent(full, OPTIONS.withToolChoice(ToolChoice.REQUIRED)).at("/tool_choice/type"))
          .hasToString("\"any\"");
    }

    @Test
    void may_have_pictures_and_documents_from_either_side() throws Exception {
      var picture = Media.of("image/png", new byte[] {1});
      var order = Media.of("application/pdf", new byte[] {2}).named("order.pdf");
      var note = Media.of("text/plain", "Ten.".getBytes());
      var sound = Media.of("audio/wav", new byte[] {3}).named("call.wav");
      var call = new ToolCall("c1", "read", "not json");
      var body =
          sent(
              HOW_MANY.withActiveTurn(
                  Turn.of(List.of(new Text("Count."), picture, order, note, sound))
                      .with(
                          new Exchange(
                              List.of(call),
                              List.of(new ToolResult("c1", List.of(new Text(" "), order), true)),
                              List.of()))));
      assertThat(messages(body))
          .containsExactly(
              "user: Count. | image | document | document"
                  + " | [call.wav (audio/wav) cannot be shown to you]*",
              "assistant: call c1",
              "user: failed *");
      assertThat(body.at("/messages/0/content/1/source").toString())
          .contains("\"media_type\":\"image/png\"", "\"data\":\"AQ==\"");
      assertThat(body.at("/messages/0/content/2/title").asText()).isEqualTo("order.pdf");
      assertThat(body.at("/messages/0/content/3/source/data").asText()).isEqualTo("Ten.");
      assertThat(body.at("/messages/1/content/0/input").toString())
          .isEqualTo("{\"unreadable\":\"not json\"}");
      assertThat(body.at("/messages/2/content/0/content").findValuesAsText("type"))
          .containsExactlyInAnyOrder("document", "base64");
    }

    @Test
    void is_remembered_up_to_a_picture_or_a_document_that_comes_last() throws Exception {
      var picture = Media.of("image/png", new byte[] {1});
      var order = Media.of("application/pdf", new byte[] {2});
      var context =
          HOW_MANY
              .withHistory(
                  List.of(Turn.of(List.of(new Text("Look."), order)).ended(new Result.Failed())))
              .withActiveTurn(Turn.of(List.of(new Text("Count."), picture)));
      assertThat(messages(sent(context)))
          .containsExactly(
              "user: Look. | document",
              "assistant: (The previous attempt to answer did not complete.)*",
              "user: Count. | image*");
      assertThat(messages(sent(HOW_MANY.withActiveTurn(Turn.of(List.of(order))))))
          .containsExactly("user: document*");
    }

    @Test
    void says_so_when_a_picture_is_too_big_to_send() throws Exception {
      var huge = Media.of("image/png", new byte[7_500_001]);
      var body = sent(HOW_MANY.withActiveTurn(Turn.of(List.of(huge))));
      assertThat(messages(body))
          .containsExactly("user: [something (image/png) cannot be shown to you]*");
    }

    @Test
    void has_room_for_nothing_that_belongs_to_another_vendor() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var foreign = new VendorData("openai", THOUGHT);
      var unsigned = new VendorData("anthropic", THOUGHT.replace("signed", ""));
      var body =
          sent(
              HOW_MANY.with(
                  new Exchange(
                      List.of(foreign, unsigned, new Commentary("Looking."), call),
                      List.of(ToolResult.of(call, "10")),
                      List.of())));
      assertThat(messages(body)).contains("assistant: Looking. | call c1");
      assertThat(body.has("thinking")).isFalse();
    }
  }

  @Nested
  class Settings {

    @Test
    void are_not_sent_unless_somebody_set_them() throws Exception {
      assertThat(sent(HOW_MANY).properties())
          .extracting(Map.Entry::getKey)
          .containsExactlyInAnyOrder("model", "max_tokens", "system", "messages");
    }

    @Test
    void all_arrive() throws Exception {
      var body =
          sent(
              HOW_MANY.withTools(List.of(READ)),
              OPTIONS
                  .withMaxOutputTokens(5000)
                  .withAnswerSchema(
                      new Schema(
                          """
                          {"anyOf":[{"type":"object","properties":\
                          {"properties":{"type":"object","properties":{}}}}]}\
                          """))
                  .withProperty(AnthropicProperties.EFFORT, AnthropicEffort.XHIGH)
                  .withProperty(AnthropicProperties.THINKING_BUDGET, 2048)
                  .withProperty(
                      AnthropicProperties.SERVICE_TIER, AnthropicServiceTier.STANDARD_ONLY));
      assertThat(body.get("max_tokens").asInt()).isEqualTo(5000);
      assertThat(body.at("/output_config/effort").asText()).isEqualTo("xhigh");
      assertThat(body.at("/output_config/format/type").asText()).isEqualTo("json_schema");
      assertThat(body.at("/output_config/format/schema").toString())
          .isEqualTo(
              "{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"properties\":{\"type\":"
                  + "\"object\",\"properties\":{},\"additionalProperties\":false}},"
                  + "\"additionalProperties\":false}]}");
      assertThat(body.at("/thinking/type").asText()).isEqualTo("enabled");
      assertThat(body.at("/thinking/budget_tokens").asInt()).isEqualTo(2048);
      assertThat(body.get("service_tier").asText()).isEqualTo("standard_only");
      assertThat(body.at("/tools/0/input_schema/type").asText()).isEqualTo("object");
      assertThat(body.at("/tools/0/input_schema/required").toString()).isEqualTo("[\"name\"]");
      assertThat(body.at("/tools/0/input_schema/$defs/name/type").asText()).isEqualTo("string");
    }

    @ParameterizedTest
    @CsvSource({
      "           , false, ,              false, false",
      "           , true,  adaptive,      true,  true",
      "ADAPTIVE   , true,  adaptive,      true,  true",
      "ENABLED    , true,  enabled,       true,  true",
      "DISABLED   , true,  disabled,      false, false",
      "BETWEEN_TOOLS, true, between_tools, false, false"
    })
    void about_thinking_decide_what_becomes_of_thoughts(
        AnthropicThinkingType type, boolean thought, String sent, boolean mayDrop, boolean kept)
        throws Exception {
      var context = thought ? HOW_MANY.with(exchange("c1", "10")) : HOW_MANY;
      var options =
          type == null ? OPTIONS : OPTIONS.withProperty(AnthropicProperties.THINKING_TYPE, type);
      try (var vendor = new FakeAnthropic(it -> respond(it, 200, message("end_turn", "", TEN)))) {
        AnthropicProvider.of(it ->
                it.client(vendor.client.withOptions(more -> more.putHeader("anthropic-beta", "b"))))
            .infer(context, options);
        var body = vendor.received.getFirst();
        assertThat(body.at("/thinking/type").asText(null)).isEqualTo(sent);
        assertThat(
                body.at("/thinking/block_binding/prefix_mismatch_behavior")
                    .asText("")
                    .equals("drop_block"))
            .isEqualTo(mayDrop);
        assertThat(vendor.betas.getFirst().contains("thinking-binding-controls-2026-08-01"))
            .isEqualTo(mayDrop);
        assertThat(Arrays.asList(vendor.betas.getFirst().split(", *")))
            .as("the client's own")
            .contains("b");
        assertThat(body.get("messages").toString().contains("signed")).isEqualTo(kept);
      }
    }

    @Test
    void that_make_no_sense_are_found_before_anybody_is_asked() throws Exception {
      try (var vendor = new FakeAnthropic(it -> respond(it, 500, "{}"))) {
        var provider = AnthropicProvider.of(it -> it.client(vendor.client));
        var tooMuch =
            OPTIONS
                .withMaxOutputTokens(2048)
                .withProperty(AnthropicProperties.THINKING_BUDGET, 2048);
        var tooLittle = OPTIONS.withProperty(AnthropicProperties.THINKING_BUDGET, 100);
        var wrong = OPTIONS.withProperty("anthropic.effort", "extreme");
        assertThatThrownBy(() -> provider.validate(tooMuch)).hasMessageContaining("leaves nothing");
        assertThatThrownBy(() -> provider.validate(tooLittle))
            .hasMessageContaining("at least 1024");
        assertThatThrownBy(() -> provider.validate(wrong)).hasMessageContaining("LOW, MEDIUM");
        assertThatThrownBy(() ->
                AnthropicProvider.of(
                    it -> it.client(vendor.client).property("openai.service_tier", "flex")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnthropicProvider.of(_ -> {}))
            .isInstanceOf(IllegalStateException.class);
        assertThat(vendor.received).isEmpty();
      }
    }

    @Test
    void that_nobody_knows_are_mentioned_once_and_never_sent() throws Exception {
      var log = (Logger) LoggerFactory.getLogger(AnthropicSettings.class);
      var heard = new ListAppender<ILoggingEvent>();
      heard.start();
      log.addAppender(heard);
      try (var vendor = new FakeAnthropic(it -> respond(it, 200, message("end_turn", "", TEN)))) {
        var provider =
            AnthropicProvider.of(it -> it.client(vendor.client).property("anthropic.seed", "42"));
        var options =
            OPTIONS.withProperty("anthropic.top_k", "3").withProperty("openai.service_tier", "no");
        provider.validate(options);
        provider.infer(HOW_MANY, options);
        provider.infer(HOW_MANY, options);
        assertThat(heard.list)
            .extracting(it -> it.getFormattedMessage().split(" ")[0])
            .containsExactly("anthropic.seed", "anthropic.top_k");
        assertThat(vendor.received.toString()).doesNotContain("42", "top_k", "service_tier");
      } finally {
        log.detachAppender(heard);
      }
    }
  }

  @Nested
  class Thoughts_that_were_dropped {

    private static final InferenceContext WITH_A_TOOL = HOW_MANY.withTools(List.of(READ));

    private static List<String> warnings(String more, InferenceOptions options) throws Exception {
      try (var warnings = new Warnings();
          var vendor = new FakeAnthropic(it -> respond(it, 200, message("end_turn", more, TEN)))) {
        AnthropicProvider.of(it -> it.client(vendor.client)).infer(WITH_A_TOOL, options);
        return warnings.heard();
      }
    }

    @Test
    void are_mentioned_with_where_to_look() throws Exception {
      assertThat(warnings("," + dropped("prefix_binding_mismatch"), OPTIONS))
          .singleElement()
          .asString()
          .contains("dropped 2", "messages.1.content.0");
    }

    /** Another model cannot read them, and there is nothing to be done about it. */
    @ParameterizedTest
    @ValueSource(strings = {"model_binding_mismatch", "organization_binding_mismatch", "new"})
    void are_not_if_nobody_changed_anything(String reason) throws Exception {
      assertThat(warnings("," + dropped(reason), OPTIONS)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "",
          ",\"input_transformations\":[]",
          ",\"input_transformations\":null",
          ",\"input_transformations\":[{\"type\":\"thinking_mismatch_allowed\",\"reason\":\"prefix_binding_mismatch\"}]"
        })
    void are_not_if_there_were_none(String more) throws Exception {
      assertThat(warnings(more, OPTIONS)).isEmpty();
    }

    @Test
    void are_not_if_varve_took_the_tools_away() throws Exception {
      assertThat(
              warnings(
                  "," + dropped("prefix_binding_mismatch"),
                  OPTIONS.withToolChoice(ToolChoice.ANSWER)))
          .isEmpty();
    }
  }

  @Nested
  class What_came_back {

    @Test
    void is_kept_in_order_when_it_asks_for_a_tool() throws Exception {
      String redacted = "{\"type\":\"redacted_thinking\",\"data\":\"xyz\"}";
      var result =
          (ToolCalls)
              asked(it ->
                  respond(
                      it,
                      200,
                      message(
                          "tool_use", "", THOUGHT, redacted, text("Looking."), text(" "), CALL)));
      assertThat(result.usage()).isEqualTo(USAGE);
      assertThat(result.content())
          .hasSize(4)
          .startsWith(THOUGHTS_AS_KEPT)
          .endsWith(new Commentary("Looking."), new ToolCall("c1", "read", "{\"name\":\"order\"}"));
      var next = sent(HOW_MANY.with(result.with(List.of(new ToolResult("c1", List.of(), false)))));
      assertThat(messages(next))
          .contains("assistant: thinking | redacted_thinking | Looking. | call c1");
    }

    @ParameterizedTest
    @CsvSource({
      "end_turn, text, Answer",
      "max_tokens, text, Truncated",
      "model_context_window_exceeded, text, Truncated",
      "max_tokens, call, Failure",
      "max_tokens, thought, Failure",
      "end_turn, nothing, Failure",
      "schema_enforcement_failed, call, Failure"
    })
    void is_only_an_answer_if_it_is_whole(String reason, String what, String expected)
        throws Exception {
      String[] content =
          switch (what) {
            case "text" -> new String[] {TEN};
            case "call" -> new String[] {CALL};
            case "thought" -> new String[] {THOUGHT};
            default -> new String[] {};
          };
      var result = asked(it -> respond(it, 200, message(reason, "", content)));
      assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
      assertThat(result.usage()).isEqualTo(USAGE);
      if (result instanceof Failure failure) {
        assertThat(failure.kind())
            .isEqualTo(reason.startsWith("schema") ? Kind.TRANSIENT : Kind.PERMANENT);
      }
    }

    @Test
    void may_be_a_refusal() throws Exception {
      String why =
          ",\"stop_details\":{\"type\":\"refusal\",\"category\":\"cyber\",\"explanation\":\"No.\"}";
      assertThat(asked(it -> respond(it, 200, message("refusal", why, TEN))))
          .isEqualTo(new Refusal("No.", USAGE));
    }

    @Test
    void says_nothing_of_a_cache_that_was_not_used_but_none_is_a_number() throws Exception {
      String body =
          message("end_turn", "", TEN).replace(USED, "{\"input_tokens\":20,\"output_tokens\":7}");
      assertThat(asked(it -> respond(it, 200, body)).usage())
          .isEqualTo(
              new Usage(
                  "some-model-v2",
                  OptionalInt.of(20),
                  OptionalInt.of(7),
                  OptionalInt.of(0),
                  OptionalInt.of(0),
                  OptionalInt.empty()));
    }

    @ParameterizedTest
    @CsvSource({
      "429, TRANSIENT",
      "529, TRANSIENT",
      "500, TRANSIENT",
      "409, TRANSIENT",
      "400, PERMANENT",
      "401, PERMANENT"
    })
    void may_be_a_failure_and_is_not_asked_for_again(int status, Kind kind) throws Exception {
      String error = "{\"type\":\"error\",\"error\":{\"type\":\"some_error\",\"message\":\"why\"}}";
      try (var vendor = new FakeAnthropic(it -> respond(it, status, error))) {
        assertThat(AnthropicProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS))
            .isInstanceOfSatisfying(
                Failure.class,
                it -> {
                  assertThat(it.kind()).isEqualTo(kind);
                  assertThat(it.usage()).isEqualTo(Usage.unreported("some-model"));
                });
        assertThat(vendor.received).hasSize(1);
      }
    }

    @Test
    void is_no_different_when_a_great_deal_was_allowed() throws Exception {
      try (var vendor = new FakeAnthropic(it -> respond(it, 200, message("end_turn", "", TEN)))) {
        var provider = AnthropicProvider.of(it -> it.apiKey("none").baseUrl(vendor.url));
        assertThat(provider.infer(HOW_MANY, OPTIONS.withMaxOutputTokens(64_000)))
            .isInstanceOf(Answer.class);
        provider.close();
      }
    }

    @Test
    void is_not_waited_for_longer_than_allowed_nor_asked_for_twice() throws Exception {
      try (var broken = new FakeAnthropic(it -> respond(it, 500, "{}"));
          var provider = AnthropicProvider.of(it -> it.apiKey("none").baseUrl(broken.url))) {
        assertThat(provider.infer(HOW_MANY, OPTIONS)).isInstanceOf(Failure.class);
        assertThat(broken.received).hasSize(1);
      }
      var release = new CountDownLatch(1);
      try (var stuck =
              new FakeAnthropic(_ -> {
                try {
                  release.await();
                } catch (InterruptedException _) {
                  Thread.currentThread().interrupt();
                }
              });
          var provider =
              AnthropicProvider.of(
                  it -> it.apiKey("none").baseUrl(stuck.url).timeout(Duration.ofMillis(300)))) {
        try {
          assertTimeoutPreemptively(
              Duration.ofSeconds(5),
              () ->
                  assertThat(provider.infer(HOW_MANY, OPTIONS))
                      .isInstanceOfSatisfying(
                          Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN)));
        } finally {
          release.countDown();
        }
      }
    }

    @Test
    void leaves_open_a_client_that_somebody_else_made() {
      var closed = new AtomicBoolean();
      var lent =
          (AnthropicClient)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {AnthropicClient.class},
                  (proxy, method, _) -> {
                    closed.compareAndSet(false, method.getName().equals("close"));
                    return method.getName().equals("withOptions") ? proxy : null;
                  });
      AnthropicProvider.of(it -> it.client(lent)).close();
      assertThat(closed).isFalse();
    }
  }

  @Nested
  class A_reply_that_makes_no_sense {

    @ParameterizedTest
    @ValueSource(strings = {"<html>Bad Gateway</html>", "{}", ""})
    void does_not_say_the_model_never_answered(String body) throws Exception {
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"id\":\"c1\"", "\"name\":\"read\""})
    void may_call_a_tool_without_saying_which(String missing) throws Exception {
      String call = CALL.replace(missing, missing.substring(0, missing.indexOf(':')) + ":\"\"");
      assertThat(asked(it -> respond(it, 200, message("tool_use", "", call))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it called a tool without saying which", USAGE));
    }

    @Test
    void may_give_two_calls_the_same_id() throws Exception {
      assertThat(asked(it -> respond(it, 200, message("tool_use", "", CALL, CALL))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it gave two calls the same id", USAGE));
    }

    /** As LM Studio does. */
    @ParameterizedTest
    @ValueSource(strings = {"", ",\"signature\":\"\"", ",\"signature\":null"})
    void may_have_a_thought_that_nobody_signed(String signature) throws Exception {
      String thought = "{\"type\":\"thinking\",\"thinking\":\"hmm\"%s}".formatted(signature);
      assertThat(asked(it -> respond(it, 200, message("end_turn", "", thought, TEN))))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), USAGE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999", "-1"})
    void may_miscount_without_costing_us_the_answer(String count) throws Exception {
      String body =
          message("end_turn", "", TEN).replace("\"output_tokens\":7", "\"output_tokens\":" + count);
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(Answer.class, it -> assertThat(it.usage().output()).isEmpty());
    }
  }
}
