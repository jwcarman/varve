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
package org.jwcarman.varve.bedrock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.jwcarman.varve.bedrock.FakeBedrock.fail;
import static org.jwcarman.varve.bedrock.FakeBedrock.respond;
import static org.jwcarman.varve.bedrock.FakeBedrock.send;
import static org.jwcarman.varve.bedrock.FakeBedrock.stream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import org.jwcarman.varve.spi.Rendering;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;
import tools.jackson.databind.JsonNode;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class BedrockProviderTest {

  private static final String CLAUDE = "us.anthropic.claude-some";
  private static final InferenceContext HOW_MANY =
      InferenceContext.of("Count things.", "How many?");
  private static final InferenceOptions OPTIONS = InferenceOptions.of(CLAUDE);
  private static final ToolDescriptor READ =
      new ToolDescriptor(
          "read",
          "Reads a document.",
          new Schema(
              """
              {"type":"object","properties":{"name":{"type":"string"},"page":{"minimum":1,\
              "multipleOf":0.5,"nullable":null,"deprecated":false}},"required":["name"]}\
              """));

  /** 20 that were new, 64 from a cache and 16 into one. */
  private static final String USED =
      """
      {"inputTokens":20,"outputTokens":7,"totalTokens":107,"cacheReadInputTokens":64,\
      "cacheWriteInputTokens":16}\
      """;

  private static final Usage USAGE =
      new Usage(
          CLAUDE,
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.of(16),
          OptionalInt.empty());

  private static final String THOUGHT =
      "{\"reasoningContent\":{\"reasoningText\":{\"text\":\"hmm\",\"signature\":\"signed\"}}}";
  private static final String TEN = text("Ten.");
  private static final String CALL =
      "{\"toolUse\":{\"toolUseId\":\"c1\",\"name\":\"read\",\"input\":{\"name\":\"order\"}}}";
  private static final VendorData THOUGHTS =
      new VendorData(
          "aws.bedrock",
          "{\"model\":\"" + CLAUDE + "\",\"text\":\"hmm\",\"signature\":\"signed\"}");

  private static String text(String text) {
    return "{\"text\":\"%s\"}".formatted(text);
  }

  private static String message(String reason, String... content) {
    return """
    {"output":{"message":{"role":"assistant","content":[%s]}},"stopReason":"%s","usage":%s,\
    "metrics":{"latencyMs":1}}\
    """
        .formatted(String.join(",", content), reason, USED);
  }

  private static InferenceResult asked(FakeBedrock.Reply reply) throws Exception {
    return asked(reply, HOW_MANY, OPTIONS);
  }

  private static InferenceResult asked(
      FakeBedrock.Reply reply, InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeBedrock(reply)) {
      var provider = vendor.provider();
      return provider.infer(context, options);
    }
  }

  private static InferenceResult listened(FakeBedrock.Reply reply, InferenceNarrator narrator)
      throws Exception {
    try (var vendor = new FakeBedrock(reply)) {
      var provider = vendor.provider();
      return provider.infer(HOW_MANY, OPTIONS, narrator);
    }
  }

  private static JsonNode sent(InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeBedrock(it -> respond(it, 200, message("end_turn", TEN)))) {
      var provider = vendor.provider();
      provider.infer(context, options);
      return vendor.received.getFirst();
    }
  }

  private static JsonNode sent(InferenceContext context) throws Exception {
    return sent(context, OPTIONS);
  }

  private static Stream<JsonNode> each(JsonNode array) {
    return StreamSupport.stream(array.spliterator(), false);
  }

  /** Who said what, briefly. */
  private static List<String> messages(JsonNode body) {
    return each(body.get("messages"))
        .map(message ->
            message.get("role").asString()
                + ": "
                + String.join(
                    " | ", each(message.get("content")).map(BedrockProviderTest::brief).toList()))
        .toList();
  }

  private static String brief(JsonNode block) {
    String type = block.propertyNames().iterator().next();
    return switch (type) {
      case "text" -> block.get("text").asString();
      case "cachePoint" -> "*";
      case "toolUse" -> "call " + block.at("/toolUse/toolUseId").asString();
      case "toolResult" ->
          (block.at("/toolResult/status").asString().equals("error") ? "failed " : "result ")
              + String.join(
                  ", ",
                  each(block.at("/toolResult/content")).map(BedrockProviderTest::brief).toList());
      case "document" -> "document " + block.at("/document/name").asString();
      default -> type;
    };
  }

  private static Exchange exchange(String id, String result) {
    var call = new ToolCall(id, "read", "{}");
    return new Exchange(List.of(THOUGHTS, call), List.of(ToolResult.of(call, result)), List.of());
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

  private static String delta(int index, String delta) {
    return "{\"contentBlockIndex\":%d,\"delta\":%s}".formatted(index, delta);
  }

  private static String thought(String field, String value) {
    return "{\"reasoningContent\":{\"%s\":\"%s\"}}".formatted(field, value);
  }

  private static final String DELTA = "contentBlockDelta";
  private static final String METADATA = "{\"usage\":" + USED + ",\"metrics\":{\"latencyMs\":1}}";

  private static String stop(String reason) {
    return "{\"stopReason\":\"%s\"}".formatted(reason);
  }

  @Nested
  class Listening {

    @Test
    void changes_how_it_is_asked_but_not_what_comes_back() throws Exception {
      var expected = asked(it -> respond(it, 200, message("end_turn", THOUGHT, TEN)));
      var page = new Page();
      assertThat(
              listened(
                  it ->
                      stream(
                          it,
                          "messageStart",
                          "{\"role\":\"assistant\"}",
                          DELTA,
                          delta(0, thought("text", "hmm")),
                          DELTA,
                          delta(0, thought("signature", "signed")),
                          "contentBlockStop",
                          "{\"contentBlockIndex\":0}",
                          DELTA,
                          delta(1, text("Te")),
                          DELTA,
                          delta(1, text("n.")),
                          "somethingNew",
                          "{}",
                          "messageStop",
                          stop("end_turn"),
                          "metadata",
                          METADATA),
                  page))
          .isEqualTo(expected)
          .isEqualTo(new Answer(List.of(THOUGHTS, new Text("Ten.")), USAGE));
      assertThat(page.heard).containsExactly("(hmm)", "Te", "n.");
    }

    @Test
    void asks_the_same_question_somewhere_else() throws Exception {
      try (var vendor = new FakeBedrock(it -> respond(it, 500, "{}"))) {
        var provider = vendor.provider();
        var context = HOW_MANY.withTools(List.of(READ)).with(exchange("c1", "10"));
        var options =
            OPTIONS
                .withMaxOutputTokens(9)
                .withAnswerSchema(new Schema("{\"type\":\"object\"}"))
                .withProperty(BedrockProperties.SERVICE_TIER, BedrockServiceTier.FLEX);
        provider.infer(context, options);
        provider.infer(context, options, new Page());
        assertThat(vendor.received).hasSize(2);
        assertThat(vendor.received.get(1)).isEqualTo(vendor.received.get(0));
        assertThat(vendor.received.get(0).has("additionalModelRequestFields")).isTrue();
        assertThat(vendor.paths.get(0)).endsWith("/converse");
        assertThat(vendor.paths.get(1)).endsWith("/converse-stream");
      }
    }

    @Test
    void puts_a_tool_call_back_together() throws Exception {
      assertThat(
              listened(
                  it ->
                      stream(
                          it,
                          "contentBlockStart",
                          """
                          {"contentBlockIndex":0,"start":{"toolUse":{"toolUseId":"c1",\
                          "name":"read"}}}\
                          """,
                          DELTA,
                          delta(0, "{\"toolUse\":{\"input\":\"{\\\"name\\\":\"}}"),
                          DELTA,
                          delta(0, "{\"toolUse\":{\"input\":\"\\\"order\\\"}\"}}"),
                          "contentBlockStart",
                          """
                          {"contentBlockIndex":1,"start":{"toolUse":{"toolUseId":"c2",\
                          "name":"list"}}}\
                          """,
                          "messageStop",
                          stop("tool_use"),
                          "metadata",
                          METADATA),
                  new Page()))
          .isEqualTo(
              new ToolCalls(
                  List.of(
                      new ToolCall("c1", "read", "{\"name\":\"order\"}"),
                      new ToolCall("c2", "list", "{}")),
                  USAGE));
    }

    @Test
    void keeps_a_thought_that_nobody_may_read() throws Exception {
      String hidden = "{\"reasoningContent\":{\"redactedContent\":\"AQID\"}}";
      var whole = asked(it -> respond(it, 200, message("end_turn", hidden, TEN)));
      var page = new Page();
      assertThat(
              listened(
                  it ->
                      stream(
                          it,
                          DELTA,
                          delta(0, hidden),
                          DELTA,
                          delta(1, TEN),
                          "messageStop",
                          stop("end_turn"),
                          "metadata",
                          METADATA),
                  page))
          .isEqualTo(whole)
          .isInstanceOfSatisfying(
              Answer.class,
              it -> assertThat(it.content()).hasSize(2).first().isInstanceOf(VendorData.class));
      assertThat(page.heard).containsExactly("Ten.");
    }

    @Test
    void does_not_pass_on_arguments_that_nobody_can_read() throws Exception {
      assertThat(
              listened(
                  it ->
                      stream(
                          it,
                          "contentBlockStart",
                          """
                          {"contentBlockIndex":0,"start":{"toolUse":{"toolUseId":"c1",\
                          "name":"read"}}}\
                          """,
                          DELTA,
                          delta(0, "{\"toolUse\":{\"input\":\"{oops\"}}"),
                          "messageStop",
                          stop("tool_use"),
                          "metadata",
                          METADATA),
                  new Page()))
          .isEqualTo(
              new Failure(
                  Kind.TRANSIENT, "it called a tool with arguments nobody can read", USAGE));
    }

    @ParameterizedTest
    @CsvSource({
      "throttlingException, TRANSIENT",
      "modelStreamErrorException, TRANSIENT",
      "internalServerException, TRANSIENT",
      "validationException, PERMANENT",
      ", UNKNOWN"
    })
    void half_an_answer_is_none(String error, Kind kind) throws Exception {
      assertThat(
              listened(
                  it -> {
                    stream(it, DELTA, delta(0, text("Te")));
                    if (error != null) {
                      send(it, error, "{\"message\":\"why\"}");
                    }
                  },
                  new Page()))
          .isInstanceOfSatisfying(Failure.class, it -> assertThat(it.kind()).isEqualTo(kind));
    }

    @Test
    void an_answer_is_one_even_if_nobody_says_what_it_used() throws Exception {
      assertThat(
              listened(
                  it -> stream(it, DELTA, delta(0, TEN), "messageStop", stop("end_turn")),
                  new Page()))
          .isEqualTo(new Answer(List.of(new Text("Ten.")), Usage.unreported(CLAUDE)));
    }

    /** Every word that nobody hears still costs something. */
    @Test
    void ends_the_call_when_whoever_listens_cannot_go_on() throws Exception {
      var ended = new CountDownLatch(1);
      try (var vendor =
          new FakeBedrock(it -> {
            stream(it);
            try {
              while (!ended.await(10, TimeUnit.MILLISECONDS)) {
                send(it, DELTA, delta(0, TEN));
              }
            } catch (InterruptedException _) {
              Thread.currentThread().interrupt();
            } catch (IOException _) {
              ended.countDown();
            }
          })) {
        var provider = vendor.provider();
        InferenceNarrator clumsy =
            new InferenceNarrator() {
              @Override
              public void text(String piece) {
                throw new IllegalStateException("clumsy");
              }

              @Override
              public void thinking(String piece) {
                // Never here.
              }
            };
        assertThatThrownBy(() -> provider.infer(HOW_MANY, OPTIONS, clumsy)).hasMessage("clumsy");
        assertThat(ended.await(5, TimeUnit.SECONDS)).isTrue();
      }
    }

    @Test
    void is_done_on_the_thread_of_whoever_asked_and_its_mistakes_are_its_own() {
      var asker = Thread.currentThread();
      var heardOn = new ArrayList<Thread>();
      InferenceNarrator clumsy =
          new InferenceNarrator() {
            @Override
            public void text(String piece) {
              heardOn.add(Thread.currentThread());
              throw new IllegalStateException("clumsy");
            }

            @Override
            public void thinking(String piece) {
              // Never here.
            }
          };
      assertThatThrownBy(() ->
              listened(
                  it -> stream(it, DELTA, delta(0, TEN), "messageStop", stop("end_turn")), clumsy))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("clumsy");
      assertThat(heardOn).containsExactly(asker);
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
                        .ended(new Result.Answered(List.of(THOUGHTS, new Text("A clerk."))))))
            .withState(List.of(new Section("person", "Ada.")))
            .withMemory(List.of(new Section("notes", "Ten yesterday.")))
            .withAmbient(clock("Noon."));

    private final InferenceOptions remembering =
        OPTIONS.withProperty(BedrockProperties.CACHE_TTL, BedrockCacheTtl.FIVE_MINUTES);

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
    void is_sent_with_what_changes_least_first_and_never_twice_in_a_row_from_one_side()
        throws Exception {
      var body = sent(full);
      assertThat(body.at("/system/0/text").asString()).isEqualTo("Count things.");
      assertThat(messages(body))
          .containsExactly(
              "user: <summary kind=\"spring\">\nThey sell chairs.\n</summary> | Still there?",
              "assistant: (The previous attempt to answer did not complete.)",
              "user: Who are you?",
              "assistant: call c0",
              "user: result a badge",
              "assistant: A clerk.",
              "user: " + KNOWN + " | And today? | " + NOON);
      assertThat(body.toString()).doesNotContain("cachePoint");
    }

    @Test
    void keeps_its_thoughts_for_as_long_as_the_turn_lasts() throws Exception {
      var body = sent(full.with(exchange("c1", "10")).with(exchange("c2", "11")), remembering);
      assertThat(messages(body))
          .endsWith(
              "assistant: A clerk. | *",
              "user: " + KNOWN + " | And today? | " + NOON,
              "assistant: reasoningContent | call c1",
              "user: result 10 | *",
              "assistant: reasoningContent | call c2",
              "user: result 11 | *");
      assertThat(body.at("/messages/7/content/0/reasoningContent/reasoningText").toString())
          .contains("\"text\":\"hmm\"", "\"signature\":\"signed\"");
      assertThat(body.at("/system/1").has("cachePoint")).isTrue();
      assertThat(body.toString().split("cachePoint", -1)).as("four at most").hasSize(5);
    }

    /** A thought is thrown away if anything that came before it is not as it was. */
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
        assertThat(after.get("system")).isEqualTo(before.get("system"));
        assertThat(after.get("toolConfig")).isEqualTo(before.get("toolConfig"));
        assertThat(each(after.get("messages")).toList())
            .hasSizeGreaterThan(before.get("messages").size())
            .startsWith(each(before.get("messages")).toArray(JsonNode[]::new));
      }
      assertThat(messages(requests.getLast()))
          .as("only what is new is said")
          .endsWith(
              "user: result 10 | " + NOON.replace("Noon", "One"),
              "assistant: reasoningContent | call c2",
              "user: result 11",
              "assistant: reasoningContent | call c3",
              "user: result 12 | " + NOON.replace("Noon", "Two"));
    }

    @ParameterizedTest
    @CsvSource({"FIVE_MINUTES, true, ", "ONE_HOUR, true, 1h", "DISABLED, false, "})
    void is_remembered_for_as_long_as_was_asked(BedrockCacheTtl ttl, boolean marked, String sent)
        throws Exception {
      var body = sent(full, OPTIONS.withProperty(BedrockProperties.CACHE_TTL, ttl));
      assertThat(body.at("/system/1/cachePoint/type").asString("").equals("default"))
          .isEqualTo(marked);
      assertThat(body.at("/system/1/cachePoint/ttl").asString(null)).isEqualTo(sent);
    }

    @Test
    void asks_a_model_that_must_answer_to_do_so_with_all_else_as_it_was() throws Exception {
      var context = full.with(exchange("c1", "10"));
      var before = sent(context, remembering);
      var after = sent(context, remembering.withToolChoice(ToolChoice.ANSWER));
      assertThat(after.get("toolConfig")).isEqualTo(before.get("toolConfig"));
      assertThat(messages(before)).last().isEqualTo("user: result 10 | *");
      assertThat(messages(after))
          .last()
          .isEqualTo("user: result 10 | * | Answer now, without calling a tool.");
      assertThat(messages(after)).startsWith(messages(before).subList(0, 8).toArray(String[]::new));
      assertThat(sent(HOW_MANY, OPTIONS.withToolChoice(ToolChoice.ANSWER)).toString())
          .doesNotContain("Answer now");
      assertThat(
              sent(full, OPTIONS.withToolChoice(ToolChoice.REQUIRED))
                  .at("/toolConfig/toolChoice")
                  .has("any"))
          .isTrue();
    }

    @Test
    void does_not_mention_tools_that_only_a_refused_turn_called() throws Exception {
      var refused =
          Turn.of("Something awful").with(exchange("c0", "a recipe")).ended(new Result.Refused());
      var body =
          sent(InferenceContext.of("Count things.", "How many?").withHistory(List.of(refused)));
      assertThat(body.has("toolConfig")).isFalse();
      assertThat(body.toString()).doesNotContain("awful", "recipe");
    }

    /** Bedrock turns away calls in the history if no tool is there now. */
    @Test
    void still_mentions_tools_that_were_called_when_there_are_none_any_more() throws Exception {
      var body = sent(full.withTools(List.of()), OPTIONS.withToolChoice(ToolChoice.REQUIRED));
      assertThat(body.at("/toolConfig/tools")).hasSize(1);
      assertThat(body.at("/toolConfig/tools/0/toolSpec/name").asString()).isEqualTo("read");
      assertThat(body.at("/toolConfig").has("toolChoice")).isFalse();
      assertThat(messages(body)).last().asString().endsWith("Answer now, without calling a tool.");
    }

    @Test
    void may_have_pictures_and_documents_from_either_side() throws Exception {
      var picture = Media.of("image/png", new byte[] {1});
      var order = Media.of("application/pdf", new byte[] {2}).named("order_1.pdf");
      var sound = Media.of("audio/wav", new byte[] {3}).named("call.wav");
      var call = new ToolCall("c1", "read", "not json");
      var body =
          sent(
              HOW_MANY
                  .withTools(List.of(READ))
                  .withActiveTurn(
                      Turn.of(List.of(new Text("Count."), picture, order, sound))
                          .with(
                              new Exchange(
                                  List.of(call),
                                  List.of(
                                      new ToolResult(
                                          "c1", List.of(new Text(" "), order, picture), true)),
                                  List.of()))));
      assertThat(messages(body))
          .containsExactly(
              "user: Count. | image | document order-1-pdf"
                  + " | [call.wav (audio/wav) cannot be shown to you]",
              "assistant: call c1",
              "user: failed document order-1-pdf-2, image");
      assertThat(body.at("/messages/0/content/1/image").toString())
          .contains("\"format\":\"png\"", "\"bytes\":\"AQ==\"");
      assertThat(body.at("/messages/0/content/2/document/format").asString()).isEqualTo("pdf");
      assertThat(body.at("/messages/1/content/0/toolUse/input").toString())
          .isEqualTo("{\"unreadable\":\"not json\"}");
    }

    @Test
    void says_something_with_a_document_even_if_nobody_did() throws Exception {
      var plain = Media.of("text/plain", "Ten.".getBytes());
      assertThat(messages(sent(HOW_MANY.withActiveTurn(Turn.of(List.of(plain))))))
          .containsExactly("user: (a document) | document document");
    }

    @Test
    void says_so_when_something_is_too_big_to_send() throws Exception {
      var picture = Media.of("image/png", new byte[3_750_001]);
      var paper = Media.of("application/pdf", new byte[4_500_001]);
      assertThat(messages(sent(HOW_MANY.withActiveTurn(Turn.of(List.of(picture, paper))))))
          .containsExactly(
              "user: [something (image/png) cannot be shown to you]"
                  + " | [something (application/pdf) cannot be shown to you]");
    }

    @Test
    void has_room_for_nothing_that_another_model_thought() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var foreign = new VendorData("anthropic", THOUGHTS.payload());
      var unsigned = new VendorData("aws.bedrock", THOUGHTS.payload().replace("signed", ""));
      var garbage = new VendorData("aws.bedrock", "?");
      var context =
          HOW_MANY
              .withTools(List.of(READ))
              .with(
                  new Exchange(
                      List.of(foreign, unsigned, garbage, new Commentary("Looking."), call),
                      List.of(new ToolResult("c1", List.of(), false)),
                      List.of()));
      var body = sent(context);
      assertThat(messages(body))
          .contains("assistant: Looking. | call c1", "user: result (nothing)");
      assertThat(body.has("additionalModelRequestFields")).isFalse();
      assertThat(messages(sent(full.with(exchange("c1", "1")), InferenceOptions.of("nova"))))
          .contains("assistant: call c1");
    }

    @Test
    void has_calls_of_other_vendors_under_a_name_that_is_allowed() throws Exception {
      var body = sent(HOW_MANY.with(exchange("call|" + "x".repeat(80), "10")));
      String id = body.at("/messages/1/content/1/toolUse/toolUseId").asString();
      assertThat(body.at("/messages/1/content/0/reasoningContent").isMissingNode()).isFalse();
      assertThat(id).matches("[a-zA-Z0-9_.:-]{1,64}");
      assertThat(body.at("/messages/2/content/0/toolResult/toolUseId").asString()).isEqualTo(id);
    }
  }

  @Nested
  class Settings {

    @Test
    void are_not_sent_unless_somebody_set_them() throws Exception {
      assertThat(sent(HOW_MANY).propertyNames()).containsExactlyInAnyOrder("system", "messages");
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
                  .withProperty(BedrockProperties.TEMPERATURE, 0.5f)
                  .withProperty(BedrockProperties.TOP_P, 0.25f)
                  .withProperty(BedrockProperties.EFFORT, BedrockEffort.XHIGH)
                  .withProperty(BedrockProperties.SERVICE_TIER, BedrockServiceTier.PRIORITY));
      assertThat(body.at("/inferenceConfig/maxTokens").asInt()).isEqualTo(5000);
      assertThat(body.at("/inferenceConfig/temperature").asDouble()).isEqualTo(0.5);
      assertThat(body.at("/inferenceConfig/topP").asDouble()).isEqualTo(0.25);
      assertThat(body.at("/outputConfig/effort").asString()).isEqualTo("xhigh");
      assertThat(body.at("/outputConfig/textFormat/type").asString()).isEqualTo("json_schema");
      assertThat(body.at("/outputConfig/textFormat/structure/jsonSchema/schema").asString())
          .isEqualTo(
              "{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"properties\":{\"type\":"
                  + "\"object\",\"properties\":{},\"additionalProperties\":false}},"
                  + "\"additionalProperties\":false}]}");
      assertThat(body.at("/serviceTier/type").asString()).isEqualTo("priority");
      assertThat(body.at("/toolConfig/tools/0/toolSpec/inputSchema/json").toString())
          .isEqualTo(READ.arguments().json());
    }

    @ParameterizedTest
    @CsvSource({
      "           , false, ,         false, false",
      "           , true,  adaptive, true,  true",
      "ADAPTIVE   , false, adaptive, true,  false",
      "DISABLED   , true,  disabled, false, false"
    })
    void about_thinking_decide_what_becomes_of_thoughts(
        BedrockThinkingType type, boolean thought, String sent, boolean mayDrop, boolean kept)
        throws Exception {
      var options =
          type == null ? OPTIONS : OPTIONS.withProperty(BedrockProperties.THINKING_TYPE, type);
      var body = sent(thought ? HOW_MANY.with(exchange("c1", "10")) : HOW_MANY, options);
      var more = body.path("additionalModelRequestFields");
      assertThat(more.at("/thinking/type").asString(null)).isEqualTo(sent);
      assertThat(
              more.at("/thinking/block_binding/prefix_mismatch_behavior")
                  .asString("")
                  .equals("drop_block"))
          .isEqualTo(mayDrop);
      assertThat(
              more.at("/anthropic_beta/0")
                  .asString("")
                  .equals("thinking-binding-controls-2026-08-01"))
          .isEqualTo(mayDrop);
      assertThat(body.get("messages").toString().contains("signed")).isEqualTo(kept);
    }

    @Test
    void of_claude_are_not_sent_to_another_model_that_thought() throws Exception {
      var call = new ToolCall("c1", "read", "{}");
      var own = new VendorData("aws.bedrock", THOUGHTS.payload().replace(CLAUDE, "nova"));
      var body =
          sent(
              HOW_MANY.with(
                  new Exchange(List.of(own, call), List.of(ToolResult.of(call, "10")), List.of())),
              InferenceOptions.of("nova"));
      assertThat(messages(body)).contains("assistant: reasoningContent | call c1");
      assertThat(body.has("additionalModelRequestFields")).isFalse();
    }

    @Test
    void that_make_no_sense_are_found_before_anybody_is_asked() throws Exception {
      try (var vendor = new FakeBedrock(it -> respond(it, 500, "{}"))) {
        var provider = vendor.provider();
        var wrong = OPTIONS.withProperty("bedrock.outputConfig.effort", "extreme");
        var warm = OPTIONS.withProperty("bedrock.inferenceConfig.temperature", "warm");
        var endless = OPTIONS.withProperty("bedrock.inferenceConfig.topP", "Infinity");
        assertThatThrownBy(() -> provider.validate(wrong)).hasMessageContaining("LOW, MEDIUM");
        assertThatThrownBy(() -> provider.validate(warm))
            .hasMessageContaining("must be a number, not warm");
        assertThatThrownBy(() -> provider.validate(endless)).hasMessageContaining("a number");
        assertThatThrownBy(() ->
                BedrockProvider.of(
                    it -> it.region("us-east-1").apiKey("k").property("openai.top_p", "1")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(vendor.received).isEmpty();
      }
    }

    @Test
    void must_say_who_asks_and_where() {
      assertThatThrownBy(() -> BedrockProvider.of(it -> it.region("us-east-1")))
          .hasMessageContaining("credentials(...)");
      assertThatThrownBy(() -> BedrockProvider.of(it -> it.apiKey("k")))
          .hasMessageContaining("region(...)");
      assertThatThrownBy(() ->
              BedrockProvider.of(
                  it -> it.region("us-east-1").apiKey("k").credentials(FakeBedrock.NOBODY)))
          .hasMessageContaining("not both");
    }

    @Test
    void that_nobody_knows_are_mentioned_once_and_never_sent() throws Exception {
      var log = (Logger) LoggerFactory.getLogger(BedrockSettings.class);
      var heard = new ListAppender<ILoggingEvent>();
      heard.start();
      log.addAppender(heard);
      try (var vendor = new FakeBedrock(it -> respond(it, 200, message("end_turn", TEN)));
          var provider =
              BedrockProvider.of(it -> {
                vendor.reach(it);
                it.property("bedrock.seed", "42");
              })) {
        var options =
            OPTIONS.withProperty("bedrock.topK", "3").withProperty("openai.service_tier", "no");
        provider.validate(options);
        provider.infer(HOW_MANY, options);
        provider.infer(HOW_MANY, options);
        assertThat(heard.list)
            .extracting(it -> it.getFormattedMessage().split(" ")[0])
            .containsExactly("bedrock.seed", "bedrock.topK");
        assertThat(vendor.received.toString()).doesNotContain("42", "topK", "serviceTier");
      } finally {
        log.detachAppender(heard);
      }
    }

    /** Amazon's client would rather use a key it finds than what it was given. */
    @Test
    void about_who_asks_are_not_overruled_by_what_is_lying_around() throws Exception {
      System.setProperty("aws.bearerTokenBedrock", "somebody-elses");
      try (var vendor = new FakeBedrock(it -> respond(it, 200, message("end_turn", TEN)))) {
        var provider = vendor.provider();
        provider.infer(HOW_MANY, OPTIONS);
        assertThat(vendor.authorizations)
            .singleElement()
            .asString()
            .startsWith("AWS4-HMAC-SHA256 Credential=nobody/")
            .contains("/us-east-1/bedrock/");
      } finally {
        System.clearProperty("aws.bearerTokenBedrock");
      }
    }

    @Test
    void may_be_a_key_alone() throws Exception {
      try (var vendor = new FakeBedrock(it -> respond(it, 200, message("end_turn", TEN)));
          var provider =
              BedrockProvider.of(
                  it -> it.region("us-east-1").apiKey("a-key").baseUrl(vendor.url))) {
        assertThat(provider.infer(HOW_MANY, OPTIONS)).isInstanceOf(Answer.class);
        assertThat(vendor.authorizations).containsExactly("Bearer a-key");
      }
    }
  }

  /** Claude is the only one that calls tools all the same when the shape is enforced. */
  @Nested
  class The_shape_of_an_answer {

    private static final Schema COUNT =
        new Schema(
            "{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\"}},"
                + "\"required\":[\"count\"],\"additionalProperties\":false}");
    private static final String FENCED = text("```json\\n{\\\"count\\\":10}\\n```");
    private static final Text BARE = new Text("{\"count\":10}");

    private final InferenceContext reading = HOW_MANY.withTools(List.of(READ));
    private final InferenceOptions claude = OPTIONS.withAnswerSchema(COUNT);
    private final InferenceOptions other =
        InferenceOptions.of("nvidia.nemotron").withAnswerSchema(COUNT);

    private static String said(JsonNode content) {
      return content.path(content.size() - 1).path("text").asString("");
    }

    @Test
    void is_told_to_any_other_model_that_has_tools() throws Exception {
      var body = sent(reading.with(exchange("c1", "10")), other);
      assertThat(body.has("outputConfig")).isFalse();
      assertThat(body.at("/system/0/text").asString())
          .isEqualTo("Count things.\n\n" + Rendering.shape(COUNT));
      assertThat(said(body.at("/messages/2/content"))).isEqualTo(Rendering.SHAPE_REMINDER);
      assertThat(body.at("/messages/0").toString()).doesNotContain(Rendering.SHAPE_REMINDER);
    }

    @Test
    void is_told_without_losing_what_else_is_set() throws Exception {
      var body = sent(reading, other.withProperty(BedrockProperties.EFFORT, BedrockEffort.HIGH));
      assertThat(body.at("/outputConfig").toString()).isEqualTo("{\"effort\":\"high\"}");
    }

    @Test
    void is_enforced_for_claude_and_where_there_are_no_tools() throws Exception {
      for (var body : List.of(sent(reading, claude), sent(HOW_MANY, other))) {
        assertThat(body.at("/outputConfig/textFormat/type").asString()).isEqualTo("json_schema");
        assertThat(body.at("/system/0/text").asString()).isEqualTo("Count things.");
        assertThat(said(body.at("/messages/0/content"))).isEqualTo("How many?");
      }
    }

    @Test
    void is_not_mentioned_if_nobody_asked_for_one() throws Exception {
      var body = sent(reading, InferenceOptions.of("nvidia.nemotron"));
      assertThat(body.at("/system/0/text").asString()).isEqualTo("Count things.");
      assertThat(said(body.at("/messages/0/content"))).isEqualTo("How many?");
    }

    @Test
    void comes_without_the_code_block_around_it() throws Exception {
      FakeBedrock.Reply fenced = it -> respond(it, 200, message("end_turn", FENCED));
      assertThat(asked(fenced, reading, other))
          .isInstanceOfSatisfying(
              Answer.class, it -> assertThat(it.content()).containsExactly(BARE));
      assertThat(asked(fenced, reading, claude).toString()).contains("```json");
    }

    @Test
    void is_missing_if_the_code_block_is_empty() throws Exception {
      FakeBedrock.Reply empty = it -> respond(it, 200, message("end_turn", text("```json```")));
      assertThat(asked(empty, reading, other)).isInstanceOf(Failure.class);
    }

    @Test
    void is_the_only_thing_a_code_block_is_taken_from() throws Exception {
      var page = new Page();
      listened(
          it ->
              stream(
                  it,
                  DELTA,
                  delta(0, text("```json")),
                  "messageStop",
                  stop("end_turn"),
                  "metadata",
                  METADATA),
          page);
      assertThat(page.heard).containsExactly("```json");
    }

    @Test
    void is_heard_without_it_too() throws Exception {
      try (var vendor =
          new FakeBedrock(it ->
              stream(
                  it,
                  DELTA,
                  delta(0, text("```json\\n{\\\"count\\\":")),
                  DELTA,
                  delta(0, text("10}\\n```")),
                  "messageStop",
                  stop("end_turn"),
                  "metadata",
                  METADATA))) {
        var page = new Page();
        var provider = vendor.provider();
        assertThat(provider.infer(reading, other, page))
            .isInstanceOfSatisfying(
                Answer.class, it -> assertThat(it.content()).containsExactly(BARE));
        assertThat(page.heard).containsExactly("{\"count\":", "10}");
      }
    }
  }

  @Nested
  class What_came_back {

    @Test
    void is_kept_in_order_when_it_asks_for_a_tool() throws Exception {
      String redacted = "{\"reasoningContent\":{\"redactedContent\":\"AQID\"}}";
      String call = CALL.replace("\"order\"", "\"order\",\"page\":2,\"part\":0.10,\"all\":[true]");
      var result =
          (ToolCalls)
              asked(it ->
                  respond(
                      it,
                      200,
                      message("tool_use", THOUGHT, redacted, text("Looking."), text(" "), call)));
      assertThat(result.usage()).isEqualTo(USAGE);
      assertThat(result.content())
          .hasSize(4)
          .startsWith(THOUGHTS)
          .endsWith(
              new Commentary("Looking."),
              new ToolCall(
                  "c1", "read", "{\"name\":\"order\",\"page\":2,\"part\":0.10,\"all\":[true]}"));
      var next = sent(HOW_MANY.with(result.with(List.of(new ToolResult("c1", List.of(), false)))));
      assertThat(messages(next))
          .contains("assistant: reasoningContent | reasoningContent | Looking. | call c1");
      assertThat(next.at("/messages/1/content/1/reasoningContent/redactedContent").asString())
          .isEqualTo("AQID");
    }

    @ParameterizedTest
    @CsvSource({
      "end_turn, text, Answer, ",
      "something_new, text, Answer, ",
      "max_tokens, text, Truncated, ",
      "model_context_window_exceeded, text, Truncated, ",
      "max_tokens, call, Failure, PERMANENT",
      "max_tokens, thought, Failure, PERMANENT",
      "end_turn, nothing, Failure, PERMANENT",
      "malformed_tool_use, call, Failure, TRANSIENT",
      "malformed_model_output, text, Failure, TRANSIENT"
    })
    void is_only_an_answer_if_it_is_whole(String reason, String what, String expected, Kind kind)
        throws Exception {
      String[] content =
          switch (what) {
            case "text" -> new String[] {TEN};
            case "call" -> new String[] {CALL};
            case "thought" -> new String[] {THOUGHT};
            default -> new String[] {};
          };
      var result = asked(it -> respond(it, 200, message(reason, content)));
      assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
      assertThat(result.usage()).isEqualTo(USAGE);
      if (result instanceof Failure failure) {
        assertThat(failure.kind()).isEqualTo(kind);
      }
    }

    @Test
    void is_no_good_if_it_calls_a_tool_when_it_was_told_to_answer() throws Exception {
      var result =
          asked(
              it -> respond(it, 200, message("tool_use", CALL)),
              HOW_MANY.withTools(List.of(READ)),
              OPTIONS.withToolChoice(ToolChoice.ANSWER));
      assertThat(result)
          .isEqualTo(
              new Failure(Kind.TRANSIENT, "it called a tool, though it was told to answer", USAGE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"guardrail_intervened", "content_filtered"})
    void may_be_a_refusal(String reason) throws Exception {
      assertThat(asked(it -> respond(it, 200, message(reason, TEN))))
          .isEqualTo(new Refusal(reason, USAGE));
    }

    @Test
    void says_nothing_of_a_cache_that_was_not_used_but_none_is_a_number() throws Exception {
      String body =
          message("end_turn", TEN).replace(USED, "{\"inputTokens\":20,\"outputTokens\":7}");
      assertThat(asked(it -> respond(it, 200, body)).usage())
          .isEqualTo(
              new Usage(
                  CLAUDE,
                  OptionalInt.of(20),
                  OptionalInt.of(7),
                  OptionalInt.of(0),
                  OptionalInt.of(0),
                  OptionalInt.empty()));
    }

    @ParameterizedTest
    @CsvSource({
      "429, ThrottlingException, TRANSIENT",
      "429, ModelNotReadyException, TRANSIENT",
      "408, ModelTimeoutException, TRANSIENT",
      "424, ModelErrorException, TRANSIENT",
      "500, InternalServerException, TRANSIENT",
      "503, ServiceUnavailableException, TRANSIENT",
      "502, SomethingNew, TRANSIENT",
      "400, ValidationException, PERMANENT",
      "403, AccessDeniedException, PERMANENT",
      "404, ResourceNotFoundException, PERMANENT"
    })
    void may_be_a_failure_and_is_not_asked_for_again(int status, String type, Kind kind)
        throws Exception {
      try (var vendor = new FakeBedrock(it -> fail(it, status, type))) {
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
                    assertThat(it.usage()).isEqualTo(Usage.unreported(CLAUDE));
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
              new FakeBedrock(it -> {
                try {
                  if (trickling) {
                    stream(it);
                    while (!release.await(50, TimeUnit.MILLISECONDS)) {
                      send(it, DELTA, delta(0, text("a")));
                    }
                  } else {
                    release.await();
                  }
                } catch (InterruptedException _) {
                  Thread.currentThread().interrupt();
                }
              });
          var provider =
              BedrockProvider.of(it -> {
                slow.reach(it);
                it.timeout(Duration.ofMillis(400));
              })) {
        try {
          assertTimeoutPreemptively(
              Duration.ofSeconds(5),
              () ->
                  assertThat(
                          trickling
                              ? provider.infer(HOW_MANY, OPTIONS, new Page())
                              : provider.infer(HOW_MANY, OPTIONS))
                      .isInstanceOfSatisfying(
                          Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN)));
        } finally {
          release.countDown();
        }
        assertThat(slow.received).hasSize(1);
      }
    }

    @Test
    void is_no_longer_waited_for_by_someone_who_was_interrupted() throws Exception {
      try (var vendor = new FakeBedrock(it -> respond(it, 200, message("end_turn", TEN)))) {
        var provider = vendor.provider();
        for (InferenceNarrator narrator : new InferenceNarrator[] {null, new Page()}) {
          Thread.currentThread().interrupt();
          var result =
              narrator == null
                  ? provider.infer(HOW_MANY, OPTIONS)
                  : provider.infer(HOW_MANY, OPTIONS, narrator);
          assertThat(Thread.interrupted()).isTrue();
          assertThat(result)
              .isInstanceOfSatisfying(
                  Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
        }
        assertThat(vendor.received).isEmpty();
      }
    }

    @Test
    void leaves_open_a_client_that_somebody_else_made() {
      var closed = new AtomicBoolean();
      var lent =
          (BedrockRuntimeAsyncClient)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {BedrockRuntimeAsyncClient.class},
                  (_, method, _) -> {
                    closed.compareAndSet(false, method.getName().equals("close"));
                    return null;
                  });
      BedrockProvider.of(it -> it.client(lent)).close();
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
    @ValueSource(strings = {"\"toolUseId\":\"c1\"", "\"name\":\"read\""})
    void may_call_a_tool_without_saying_which(String missing) throws Exception {
      String call = CALL.replace(missing, missing.substring(0, missing.indexOf(':')) + ":\"\"");
      assertThat(asked(it -> respond(it, 200, message("tool_use", call))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it called a tool without saying which", USAGE));
    }

    @Test
    void may_give_two_calls_the_same_id() throws Exception {
      assertThat(asked(it -> respond(it, 200, message("tool_use", CALL, CALL))))
          .isEqualTo(new Failure(Kind.TRANSIENT, "it gave two calls the same id", USAGE));
    }

    @Test
    void may_miscount_without_costing_us_the_answer() throws Exception {
      String body = message("end_turn", TEN).replace("\"outputTokens\":7", "\"outputTokens\":-1");
      assertThat(asked(it -> respond(it, 200, body)))
          .isInstanceOfSatisfying(Answer.class, it -> assertThat(it.usage().output()).isEmpty());
    }
  }
}
