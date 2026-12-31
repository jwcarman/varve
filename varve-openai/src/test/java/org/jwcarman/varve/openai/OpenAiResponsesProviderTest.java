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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.jwcarman.varve.openai.FakeOpenAi.respond;
import static org.jwcarman.varve.openai.FakeOpenAi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.openai.models.responses.ResponseReasoningItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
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
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolChoice;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result;
import org.jwcarman.varve.Usage;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class OpenAiResponsesProviderTest {

  private static final InferenceContext HOW_MANY =
      InferenceContext.of("Count things.", "How many?");
  private static final InferenceOptions OPTIONS = InferenceOptions.of("some-model");
  private static final Usage USAGE =
      new Usage(
          "some-model-v2",
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.of(9),
          OptionalInt.of(5));
  private static final ToolDescriptor READ =
      new ToolDescriptor(
          "read",
          "Reads a document.",
          new Schema(
              """
              {"type":"object","properties":{"name":{"type":"string"},"page":{"type":"integer"}},\
              "required":["name"]}\
              """));

  private static final String TEN = message("Ten.", "");
  private static final String REASONING =
      """
      {"type":"reasoning","id":"r1","encrypted_content":"secret","status":"completed",\
      "summary":[{"type":"summary_text","text":"It counted."}]}\
      """;
  private static final String CALL =
      """
      {"type":"function_call","id":"f1","call_id":"c1","name":"read",\
      "arguments":"{\\"name\\":\\"order\\"}","status":"completed"}\
      """;

  private static String message(String text, String more) {
    return """
    {"type":"message","id":"m","role":"assistant","status":"completed"%s,\
    "content":[{"type":"output_text","text":"%s","annotations":[]}]}\
    """
        .formatted(more, text);
  }

  private static String response(String status, String more, String... output) {
    return """
    {"id":"x","object":"response","created_at":1,"model":"some-model-v2","status":"%s"%s,\
    "output":[%s],"usage":{"input_tokens":100,"output_tokens":7,"total_tokens":107,\
    "input_tokens_details":{"cached_tokens":64,"cache_write_tokens":9},\
    "output_tokens_details":{"reasoning_tokens":5}}}\
    """
        .formatted(status, more, String.join(",", output));
  }

  private static String event(String type, String more) {
    return "{\"type\":\"%s\",\"sequence_number\":1,%s}".formatted(type, more);
  }

  private static String delta(String type, String text) {
    return event(
        type,
        "\"item_id\":\"m\",\"output_index\":0,\"content_index\":0,\"summary_index\":0,"
            + "\"logprobs\":[],\"delta\":\""
            + text
            + "\"");
  }

  private static InferenceResult asked(FakeOpenAi.Reply reply) throws Exception {
    try (var vendor = new FakeOpenAi(reply)) {
      return OpenAiResponsesProvider.of(it -> it.client(vendor.client)).infer(HOW_MANY, OPTIONS);
    }
  }

  private static JsonNode sent(InferenceContext context, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeOpenAi(it -> respond(it, 200, response("completed", "", TEN)))) {
      OpenAiResponsesProvider.of(it -> it.client(vendor.client)).infer(context, options);
      return vendor.received.getFirst();
    }
  }

  /** What each item is, briefly. */
  private static List<String> items(JsonNode body) {
    return body.get("input").valueStream().map(OpenAiResponsesProviderTest::brief).toList();
  }

  private static String brief(JsonNode item) {
    if (item.has("role")) {
      return item.get("role").asText() + ": " + item.get("content").asText();
    }
    return switch (item.get("type").asText()) {
      case "reasoning" -> "reasoning: " + item.get("encrypted_content").asText();
      case "function_call" -> "call: " + item.get("call_id").asText();
      default -> "result: " + item.get("output").asText();
    };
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

  private static final VendorData KEPT =
      new VendorData("openai", ResponsesReasoning.written(reasoning()).orElseThrow());

  private static ResponseReasoningItem reasoning() {
    return ResponsesReasoning.read(
            "{\"id\":\"r1\",\"encrypted\":\"secret\",\"summary\":[\"It counted.\"]}")
        .orElseThrow();
  }

  @Test
  void listening_changes_how_it_is_asked_but_not_what_comes_back() throws Exception {
    String whole = response("completed", "", REASONING, TEN);
    var expected = asked(it -> respond(it, 200, whole));
    assertThat(expected).isInstanceOf(Answer.class);
    assertThat(((Answer) expected).text()).isEqualTo("Ten.");
    assertThat(expected.usage()).isEqualTo(USAGE);
    var page = new Page();
    try (var vendor =
        new FakeOpenAi(it ->
            stream(
                it,
                delta("response.reasoning_summary_text.delta", "hmm"),
                delta("response.output_text.delta", "Te"),
                delta("response.output_text.delta", "n."),
                event("response.completed", "\"response\":" + whole)))) {
      assertThat(
              OpenAiResponsesProvider.of(it -> it.client(vendor.client))
                  .infer(HOW_MANY, OPTIONS, page))
          .isEqualTo(expected);
      assertThat(vendor.received.getFirst().get("stream").asBoolean()).isTrue();
    }
    assertThat(page.heard).containsExactly("(hmm)", "Te", "n.");
  }

  @Test
  void what_it_says_while_asking_for_a_tool_is_kept_in_order() throws Exception {
    var result =
        (ToolCalls)
            asked(it ->
                respond(
                    it,
                    200,
                    response("completed", "", REASONING, message("Let me look.", ""), CALL)));
    assertThat(result.usage()).isEqualTo(USAGE);
    assertThat(result.content())
        .hasSize(3)
        .last()
        .isEqualTo(new ToolCall("c1", "read", "{\"name\":\"order\"}"));
    assertThat(result.content().get(1)).isEqualTo(new Commentary("Let me look."));
    assertThat(result.content().getFirst())
        .isInstanceOfSatisfying(
            VendorData.class,
            it -> {
              assertThat(it.vendor()).isEqualTo("openai");
              assertThat(it.payload()).contains("r1", "secret", "It counted.");
            });
  }

  @Test
  void private_reasoning_goes_back_for_as_long_as_the_turn_lasts() throws Exception {
    var first = new ToolCall("c1", "read", "{}");
    var second = new ToolCall("c2", "read", "{}");
    var foreign = new VendorData("anthropic", "{\"id\":\"a\",\"encrypted\":\"theirs\"}");
    var one =
        new ToolCalls(List.of(KEPT, foreign, first), USAGE)
            .with(List.of(ToolResult.of(first, "10")));
    var two =
        new ToolCalls(List.of(KEPT, new Commentary("Again."), second), USAGE)
            .with(List.of(ToolResult.failed(second, "gone")));
    var context =
        HOW_MANY
            .withHistory(
                List.of(
                    Turn.of("Before?")
                        .with(one)
                        .ended(new Result.Answered(List.of(new Text("Nine."))))))
            .withState(List.of(new Section("person", "Ada.")))
            .withAmbient(List.of(new Section("clock", "Noon.")));
    var before = items(sent(context.with(one), OPTIONS));
    var later = List.of(new Section("clock", "One."));
    var after = items(sent(context.with(one).with(two).withAmbient(later), OPTIONS));
    assertThat(after)
        .containsExactly(
            "developer: Count things.",
            "user: Before?",
            "call: c1",
            "result: 10",
            "assistant: Nine.",
            """
            user: <state kind="person">
            Ada.
            </state>

            How many?

            <ambient kind="clock">
            Noon.
            </ambient>\
            """,
            "reasoning: secret",
            "call: c1",
            "result: 10",
            "reasoning: secret",
            "assistant: Again.",
            "call: c2",
            "result: Error: gone",
            "user: <ambient kind=\"clock\">\nOne.\n</ambient>")
        .startsWith(before.toArray(String[]::new));
  }

  @Test
  void the_whole_reasoning_goes_back_as_it_was() throws Exception {
    var call = new ToolCall("c1", "read", "{}");
    var exchange = new ToolCalls(List.of(KEPT, call), USAGE).with(List.of(ToolResult.of(call, "")));
    assertThat(sent(HOW_MANY.with(exchange), OPTIONS).get("input").get(2))
        .hasToString(
            "{\"id\":\"r1\",\"summary\":[{\"text\":\"It counted.\",\"type\":\"summary_text\"}],"
                + "\"type\":\"reasoning\",\"encrypted_content\":\"secret\"}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"not json", "{\"encrypted\":\"secret\"}", "{\"id\":\"r1\"}"})
  void reasoning_that_cannot_be_read_is_left_out(String payload) throws Exception {
    var call = new ToolCall("c1", "read", "{}");
    var strange = new VendorData(KEPT.vendor(), payload);
    var exchange =
        new ToolCalls(List.of(strange, call), USAGE).with(List.of(ToolResult.of(call, "10")));
    assertThat(items(sent(HOW_MANY.with(exchange), OPTIONS)))
        .containsExactly("developer: Count things.", "user: How many?", "call: c1", "result: 10");
  }

  @Test
  void a_turn_that_failed_says_so_and_one_that_was_refused_is_gone() throws Exception {
    assertThat(
            items(
                sent(
                    HOW_MANY
                        .withSummaries(List.of(new Section("spring", "They sell chairs.")))
                        .withHistory(
                            List.of(
                                Turn.of("Something awful").ended(new Result.Refused()),
                                Turn.of("Still there?").ended(new Result.Failed()))),
                    OPTIONS)))
        .containsExactly(
            "developer: Count things.",
            "user: <summary kind=\"spring\">\nThey sell chairs.\n</summary>",
            "user: Still there?",
            "system: The previous attempt to answer did not complete.",
            "user: How many?");
  }

  /** OpenAI's newer models put their own field for it last, where it is never remembered. */
  @Test
  void the_instructions_come_first() throws Exception {
    var earlier = Turn.of("Hello").ended(new Result.Failed());
    var body =
        sent(
            HOW_MANY
                .withSummaries(List.of(new Section("spring", "They sell chairs.")))
                .withHistory(List.of(earlier)),
            OPTIONS);
    assertThat(items(body)).startsWith("developer: Count things.");
    assertThat(body.has("instructions")).isFalse();
  }

  @Test
  void nothing_is_sent_that_nobody_set_and_nothing_is_kept() throws Exception {
    var body = sent(HOW_MANY, OPTIONS);
    assertThat(body.properties())
        .extracting(Map.Entry::getKey)
        .containsExactlyInAnyOrder("model", "input", "store", "include");
    assertThat(body.get("store").asBoolean()).isFalse();
    assertThat(body.get("include").toString()).isEqualTo("[\"reasoning.encrypted_content\"]");
  }

  @Test
  void every_setting_arrives() throws Exception {
    var body =
        sent(
            HOW_MANY.withTools(List.of(READ)),
            OPTIONS
                .withToolChoice(ToolChoice.ANSWER)
                .withMaxOutputTokens(500)
                .withAnswerSchema(
                    new Schema(
                        "{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\"}}}"))
                .withProperty(OpenAiProperties.REASONING_EFFORT, OpenAiReasoningEffort.LOW)
                .withProperty(OpenAiProperties.REASONING_SUMMARY, OpenAiReasoningSummary.CONCISE)
                .withProperty(OpenAiProperties.SERVICE_TIER, OpenAiServiceTier.ULTRAFAST));
    assertThat(body.get("tool_choice").asText()).isEqualTo("none");
    assertThat(body.get("max_output_tokens").asInt()).isEqualTo(500);
    assertThat(body.at("/reasoning/effort").asText()).isEqualTo("low");
    assertThat(body.at("/reasoning/summary").asText()).isEqualTo("concise");
    assertThat(body.get("service_tier").asText()).isEqualTo("ultrafast");
    assertThat(body.at("/text/format/type").asText()).isEqualTo("json_schema");
    assertThat(body.at("/text/format/strict").asBoolean()).isTrue();
    assertThat(body.at("/text/format/schema/required").toString()).isEqualTo("[\"n\"]");
    var tool = body.at("/tools/0");
    assertThat(tool.get("strict").asBoolean()).isTrue();
    assertThat(tool.at("/parameters/required").toString()).isEqualTo("[\"name\",\"page\"]");
    assertThat(tool.at("/parameters/properties/page/type").toString())
        .isEqualTo("[\"integer\",\"null\"]");
    assertThat(tool.at("/parameters/additionalProperties").asBoolean(true)).isFalse();
    assertThat(
            sent(HOW_MANY.withTools(List.of(READ)), OPTIONS.withToolChoice(ToolChoice.REQUIRED))
                .get("tool_choice")
                .asText())
        .isEqualTo("required");
  }

  @Test
  void says_what_a_tool_gives_back_if_that_is_known() throws Exception {
    String shape = "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":1}}";
    var count = new ToolDescriptor("count", "Counts.", new Schema("{\"type\":\"object\"}"));
    var body =
        sent(HOW_MANY.withTools(List.of(READ.withOutput(new Schema(shape)), count)), OPTIONS);
    assertThat(body.at("/tools/0/output_schema")).hasToString(shape);
    assertThat(body.at("/tools/0/strict").asBoolean()).isTrue();
    assertThat(body.at("/tools/1").has("output_schema")).isFalse();
  }

  @Test
  void a_shape_that_cannot_be_enforced_goes_as_it_is() throws Exception {
    String list = "{\"type\":\"array\",\"items\":{\"type\":\"string\"}}";
    var body = sent(HOW_MANY, OPTIONS.withAnswerSchema(new Schema(list)));
    assertThat(body.at("/text/format/strict").asBoolean(true)).isFalse();
    assertThat(body.at("/text/format/schema")).hasToString(list);
  }

  @Test
  void pictures_and_documents_can_come_from_either_side() throws Exception {
    var picture = Media.of("image/png", new byte[] {1});
    var document = Media.of("application/pdf", new byte[] {2}).named("order.pdf");
    var sound = Media.of("audio/wav", new byte[] {3}).named("call.wav");
    var call = new ToolCall("c1", "read", "{}");
    var context =
        InferenceContext.of("Count.", "x")
            .withActiveTurn(
                Turn.of(List.of(new Text("Count these."), picture, document, sound))
                    .with(
                        new ToolCalls(List.of(call), USAGE)
                            .with(
                                List.of(
                                    new ToolResult(
                                        "c1", List.of(new Text("See:"), picture), true)))));
    var input = sent(context, OPTIONS).get("input");
    var question = input.get(1).get("content");
    assertThat(question.findValuesAsText("type"))
        .containsExactly("input_text", "input_image", "input_file", "input_text");
    assertThat(question.get(1).get("image_url").asText()).isEqualTo("data:image/png;base64,AQ==");
    assertThat(question.get(2).get("filename").asText()).isEqualTo("order.pdf");
    assertThat(question.get(3).get("text").asText())
        .isEqualTo("[call.wav (audio/wav) cannot be shown to you]");
    assertThat(input.get(3).get("output").findValuesAsText("type"))
        .containsExactly("input_text", "input_text", "input_image");
    assertThat(input.get(3).get("output").get(0).get("text").asText()).isEqualTo("Error:");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "max_output_tokens | message  | Truncated",
        "max_output_tokens | call     | Failure",
        "max_output_tokens | nothing  | Failure",
        "content_filter    | message  | Refusal"
      })
  void an_answer_that_stopped_early_is_not_taken_for_a_whole_one(
      String reason, String what, String expected) throws Exception {
    String incomplete = ",\"incomplete_details\":{\"reason\":\"" + reason + "\"}";
    String[] output =
        switch (what) {
          case "message" -> new String[] {TEN};
          case "call" -> new String[] {CALL};
          default -> new String[] {};
        };
    var result = asked(it -> respond(it, 200, response("incomplete", incomplete, output)));
    assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
    assertThat(result.usage()).isEqualTo(USAGE);
    if (result instanceof Truncated cut) {
      assertThat(cut.text()).isEqualTo("Ten.");
    }
  }

  @Test
  void a_refusal_is_not_an_answer() throws Exception {
    String no =
        """
        {"type":"message","id":"m","role":"assistant","status":"completed",\
        "content":[{"type":"refusal","refusal":"No."}]}\
        """;
    assertThat(asked(it -> respond(it, 200, response("completed", "", no))))
        .isEqualTo(new Refusal("No.", USAGE));
  }

  @Test
  void what_it_says_on_the_way_is_not_its_answer() throws Exception {
    var result =
        (Answer)
            asked(it ->
                respond(
                    it,
                    200,
                    response(
                        "completed",
                        "",
                        message("Counting.", ",\"phase\":\"commentary\""),
                        message("Ten.", ",\"phase\":\"final_answer\""))));
    assertThat(result.content()).containsExactly(new Commentary("Counting."), new Text("Ten."));
    assertThat(result.text()).isEqualTo("Ten.");
  }

  @ParameterizedTest
  @CsvSource({
    "rate_limit_exceeded, TRANSIENT",
    "server_error, TRANSIENT",
    "invalid_prompt, PERMANENT"
  })
  void an_error_inside_an_answer_is_still_a_failure(String code, Kind kind) throws Exception {
    String error = ",\"error\":{\"code\":\"" + code + "\",\"message\":\"why\"}";
    assertThat(asked(it -> respond(it, 200, response("failed", error))))
        .isEqualTo(new Failure(kind, code + ": why", USAGE));
    try (var vendor =
        new FakeOpenAi(it ->
            stream(it, event("response.failed", "\"response\":" + response("failed", error))))) {
      assertThat(
              OpenAiResponsesProvider.of(it -> it.client(vendor.client))
                  .infer(HOW_MANY, OPTIONS, new Page()))
          .isEqualTo(new Failure(kind, code + ": why", USAGE));
    }
  }

  @ParameterizedTest
  @CsvSource({
    "invalid_prompt, Your prompt was flagged as potentially violating our usage policy.",
    "bio_policy, why",
    "image_content_policy_violation, why"
  })
  void what_a_policy_does_not_allow_is_refused(String code, String why) throws Exception {
    String error = "\"code\":\"" + code + "\",\"message\":\"" + why + "\"";
    String failed = response("failed", ",\"error\":{" + error + "}");
    var inside = new Refusal(code + ": " + why, USAGE);
    assertThat(asked(it -> respond(it, 200, failed))).isEqualTo(inside);
    assertThat(listened(event("response.failed", "\"response\":" + failed))).isEqualTo(inside);
    assertThat(listened(event("error", error)))
        .isEqualTo(new Refusal(code + ": " + why, Usage.unreported("some-model")));
    assertThat(asked(it -> respond(it, 400, "{\"error\":{\"type\":\"t\"," + error + "}}")))
        .isInstanceOfSatisfying(
            Refusal.class,
            it -> {
              assertThat(it.reason()).contains(why);
              assertThat(it.usage()).isEqualTo(Usage.unreported("some-model"));
            });
  }

  private static InferenceResult listened(String event) throws Exception {
    try (var vendor = new FakeOpenAi(it -> stream(it, event))) {
      return OpenAiResponsesProvider.of(it -> it.client(vendor.client))
          .infer(HOW_MANY, OPTIONS, new Page());
    }
  }

  /** What the agent did before it was stopped may have happened, so nobody may forget it. */
  @Test
  void an_agent_that_was_stopped_is_a_failure() throws Exception {
    String body =
        """
        {"error":{"message":"Stopped by policy.","type":"invalid_request_error",\
        "code":"misalignment_policy_violation"}}\
        """;
    assertThat(asked(it -> respond(it, 403, body)))
        .isInstanceOfSatisfying(
            Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.PERMANENT));
  }

  @Test
  void a_result_may_hold_what_can_be_shown_and_what_cannot() throws Exception {
    var call = new ToolCall("c1", "read", "{}");
    var pdf = Media.of("application/pdf", new byte[] {1}).named("order.pdf");
    var sound = Media.of("audio/wav", new byte[] {1}).named("call.wav");
    var result = new ToolResult("c1", List.of(new Text("Half of it."), pdf, sound), true);
    var exchange = new Exchange(List.of(call), List.of(result), List.of());
    var output = sent(HOW_MANY.with(exchange), OPTIONS).at("/input/3/output");
    assertThat(output.valueStream().map(it -> it.get("type").asText()))
        .containsExactly("input_text", "input_text", "input_file", "input_text");
    assertThat(output.at("/0/text").asText()).isEqualTo("Error:");
    assertThat(output.at("/1/text").asText()).isEqualTo("Half of it.");
    assertThat(output.at("/2/filename").asText()).isEqualTo("order.pdf");
    assertThat(output.at("/3/text").asText())
        .isEqualTo("[call.wav (audio/wav) cannot be shown to you]");
  }

  @Test
  void what_is_known_goes_around_a_picture() throws Exception {
    var picture = Media.of("image/png", new byte[] {1});
    var context =
        HOW_MANY
            .withActiveTurn(Turn.of(List.of(picture)))
            .withState(List.of(new Section("stock", "Ten chairs.")))
            .withAmbient(List.of(new Section("clock", "Noon.")));
    var content = sent(context, OPTIONS).get("input").valueStream().toList().getLast();
    assertThat(content.get("content").valueStream().map(it -> it.get("type").asText()))
        .containsExactly("input_text", "input_image", "input_text");
    assertThat(content.at("/content/0/text").asText()).contains("Ten chairs.");
    assertThat(content.at("/content/2/text").asText()).contains("Noon.");
  }

  @Test
  void a_vendor_that_is_down_is_a_failure_however_it_is_asked() throws Exception {
    try (var vendor = new FakeOpenAi(it -> respond(it, 503, "{}"));
        var provider =
            OpenAiResponsesProvider.of(
                it -> it.apiKey("a").baseUrl(vendor.url).organization("acme").vendor("acme"))) {
      assertThat(provider.vendor()).isEqualTo("acme");
      assertThat(provider.infer(HOW_MANY, OPTIONS)).isInstanceOf(Failure.class);
      assertThat(provider.infer(HOW_MANY, OPTIONS, new Page())).isInstanceOf(Failure.class);
      assertThat(vendor.received).hasSize(2);
    }
  }

  @Test
  void a_stream_that_just_ends_is_not_an_answer() throws Exception {
    try (var vendor = new FakeOpenAi(it -> stream(it, delta("response.output_text.delta", "Te")))) {
      assertThat(
              OpenAiResponsesProvider.of(it -> it.client(vendor.client))
                  .infer(HOW_MANY, OPTIONS, new Page()))
          .isInstanceOfSatisfying(
              Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
    }
  }

  @ParameterizedTest
  @CsvSource({
    "429, rate_limit_exceeded, TRANSIENT",
    "429, insufficient_quota, PERMANENT",
    "503, server_error, TRANSIENT",
    "409, conflict, TRANSIENT",
    "400, invalid_request_error, PERMANENT",
    "400, invalid_prompt, PERMANENT",
    "401, invalid_api_key, PERMANENT"
  })
  void a_failure_says_whether_to_try_again(int status, String code, Kind kind) throws Exception {
    String body = "{\"error\":{\"message\":\"why\",\"type\":\"t\",\"code\":\"" + code + "\"}}";
    assertThat(asked(it -> respond(it, status, body)))
        .isInstanceOfSatisfying(
            Failure.class,
            it -> {
              assertThat(it.kind()).isEqualTo(kind);
              assertThat(it.usage()).isEqualTo(Usage.unreported("some-model"));
            });
  }

  @Test
  void each_way_of_asking_refuses_what_only_the_other_can_do() throws Exception {
    try (var vendor = new FakeOpenAi(it -> respond(it, 200, response("completed", "", TEN)))) {
      var chat = OpenAiChatProvider.of(it -> it.client(vendor.client));
      var responses = OpenAiResponsesProvider.of(it -> it.client(vendor.client));
      var summary =
          OPTIONS.withProperty(OpenAiProperties.REASONING_SUMMARY, OpenAiReasoningSummary.AUTO);
      var fastest =
          OPTIONS.withProperty(OpenAiProperties.SERVICE_TIER, OpenAiServiceTier.ULTRAFAST);
      var loose = OPTIONS.withProperty(OpenAiProperties.TOOLS_STRICT, false);
      responses.validate(summary);
      responses.validate(fastest);
      chat.validate(loose);
      assertThatThrownBy(() -> chat.validate(summary)).hasMessageContaining("Responses API");
      assertThatThrownBy(() -> chat.validate(fastest)).hasMessageContaining("Responses API");
      assertThatThrownBy(() -> responses.validate(loose)).hasMessageContaining("strict");
      assertThatThrownBy(() ->
              OpenAiChatProvider.of(it ->
                  it.client(vendor.client)
                      .property(OpenAiProperties.REASONING_SUMMARY, OpenAiReasoningSummary.AUTO)))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(vendor.received).isEmpty();
    }
  }

  @Test
  void chat_enforces_the_shape_of_arguments_only_if_asked() throws Exception {
    String ten =
        """
        {"id":"x","object":"chat.completion","created":1,"model":"m","choices":[{"index":0,\
        "message":{"role":"assistant","content":"Ten."},"finish_reason":"stop"}]}\
        """;
    try (var vendor = new FakeOpenAi(it -> respond(it, 200, ten))) {
      var chat = OpenAiChatProvider.of(it -> it.client(vendor.client));
      var context = HOW_MANY.withTools(List.of(READ));
      chat.infer(context, OPTIONS);
      chat.infer(context, OPTIONS.withProperty(OpenAiProperties.TOOLS_STRICT, true));
      var loose = vendor.received.getFirst().at("/tools/0/function");
      var strict = vendor.received.getLast().at("/tools/0/function");
      assertThat(loose.has("strict")).isFalse();
      assertThat(loose.at("/parameters/required")).hasToString("[\"name\"]");
      assertThat(strict.get("strict").asBoolean()).isTrue();
      assertThat(strict.at("/parameters/required")).hasToString("[\"name\",\"page\"]");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "\"call_id\":\"\","})
  void a_call_without_an_id_is_given_one(String id) throws Exception {
    String call = CALL.replace("\"call_id\":\"c1\",", id);
    assertThat(asked(it -> respond(it, 200, response("completed", "", call, call))))
        .isInstanceOfSatisfying(
            ToolCalls.class,
            it ->
                assertThat(it.calls())
                    .hasSize(2)
                    .extracting(ToolCall::id)
                    .doesNotHaveDuplicates()
                    .allSatisfy(made -> assertThat(made).isNotBlank()));
  }

  @Test
  void two_calls_with_the_same_id_are_a_failure() throws Exception {
    assertThat(asked(it -> respond(it, 200, response("completed", "", CALL, CALL))))
        .isEqualTo(new Failure(Kind.TRANSIENT, "it gave two calls the same id", USAGE));
  }

  @Test
  void a_call_that_does_not_say_which_tool_is_a_failure() throws Exception {
    String call = CALL.replace("\"name\":\"read\"", "\"name\":\"\"");
    assertThat(asked(it -> respond(it, 200, response("completed", "", call))))
        .isEqualTo(new Failure(Kind.TRANSIENT, "it called a tool without saying which", USAGE));
  }

  @ParameterizedTest
  @ValueSource(strings = {"<html>Bad Gateway</html>", ""})
  void a_reply_that_makes_no_sense_does_not_say_the_model_never_answered(String body)
      throws Exception {
    assertThat(asked(it -> respond(it, 200, body)))
        .isInstanceOfSatisfying(Failure.class, it -> assertThat(it.kind()).isEqualTo(Kind.UNKNOWN));
  }
}
