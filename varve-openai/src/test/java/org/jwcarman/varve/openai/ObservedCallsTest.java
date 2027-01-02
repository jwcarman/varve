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

import com.openai.client.OpenAIClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.observation.VarveMetrics;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class ObservedCallsTest {

  private static final InferenceContext HOW_MANY = InferenceContext.of("Count.", "How many?");

  private final Map<String, String> told = new HashMap<>();
  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final ObservationRegistry registry = ObservationRegistry.create();

  ObservedCallsTest() {
    registry
        .observationConfig()
        .observationHandler(new VarveMetrics(meters))
        .observationHandler(
            new ObservationHandler<Observation.Context>() {
              @Override
              public void onStop(Observation.Context context) {
                context.getAllKeyValues().forEach(it -> told.put(it.getKey(), it.getValue()));
              }

              @Override
              public boolean supportsContext(Observation.Context context) {
                return true;
              }
            });
  }

  /** How many pieces had something new in them. */
  private long pieces() {
    return Stream.of("time_to_first_chunk", "time_per_output_chunk")
        .flatMap(it -> meters.find("gen_ai.client.inference." + it).timers().stream())
        .mapToLong(Timer::count)
        .sum();
  }

  private static String chunk(String delta) {
    return """
    {"id":"x","object":"chat.completion.chunk","created":1,"model":"m-2",\
    "choices":[{"index":0,"delta":%s,"finish_reason":null}]}\
    """
        .formatted(delta);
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

  private static String response(String status, String more) {
    return """
    {"id":"r-1","object":"response","created_at":1,"model":"m-2","status":"%s"%s,\
    "service_tier":"default","output":[{"type":"message","id":"m","role":"assistant",\
    "status":"completed","content":[{"type":"output_text","text":"Ten.","annotations":[]}]}],\
    "usage":{"input_tokens":100,"output_tokens":7,"total_tokens":107,\
    "input_tokens_details":{"cached_tokens":64,"cache_write_tokens":0},\
    "output_tokens_details":{"reasoning_tokens":5}}}\
    """
        .formatted(status, more);
  }

  private InferenceResult chat(FakeOpenAi.Reply reply, InferenceOptions options) throws Exception {
    try (var vendor = new FakeOpenAi(reply)) {
      return OpenAiChatProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, options);
    }
  }

  private InferenceResult responses(FakeOpenAi.Reply reply) throws Exception {
    try (var vendor = new FakeOpenAi(reply)) {
      return OpenAiResponsesProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"));
    }
  }

  @Test
  void chat_completions_says_what_was_asked_and_what_came_back() throws Exception {
    String reply =
        """
        {"id":"c-1","object":"chat.completion","created":1,"model":"m-2",\
        "service_tier":"default","choices":[{"index":0,\
        "message":{"role":"assistant","content":"Ten."},"finish_reason":"stop"}],\
        "usage":{"prompt_tokens":100,"completion_tokens":7,"total_tokens":107}}\
        """;
    chat(
        it -> respond(it, 200, reply),
        InferenceOptions.of("m")
            .withMaxOutputTokens(50)
            .withProperty(OpenAiProperties.REASONING_EFFORT, OpenAiReasoningEffort.LOW)
            .withProperty(OpenAiProperties.SERVICE_TIER, OpenAiServiceTier.AUTO));
    assertThat(told.remove("server.port")).isNotNull();
    assertThat(told.remove("server.address")).isIn("127.0.0.1", "localhost");
    assertThat(told)
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("gen_ai.operation.name", "chat"),
                Map.entry("gen_ai.provider.name", "openai"),
                Map.entry("gen_ai.request.model", "m"),
                Map.entry("gen_ai.request.max_tokens", "50"),
                Map.entry("gen_ai.request.reasoning.level", "low"),
                Map.entry("gen_ai.request.service_tier", "auto"),
                Map.entry("openai.api.type", "chat_completions"),
                Map.entry("gen_ai.response.id", "c-1"),
                Map.entry("gen_ai.response.model", "m-2"),
                Map.entry("gen_ai.response.service_tier", "default"),
                Map.entry("gen_ai.response.finish_reasons", "stop"),
                Map.entry("gen_ai.usage.input_tokens", "100"),
                Map.entry("gen_ai.usage.output_tokens", "7")));
  }

  @Test
  void chat_completions_counts_the_pieces_that_say_something() throws Exception {
    try (var vendor =
        new FakeOpenAi(it ->
            stream(
                it,
                chunk("{\"role\":\"assistant\",\"content\":\"\"}"),
                chunk("{\"reasoning_content\":\"hmm\"}"),
                chunk("{\"content\":\"Te\"}"),
                chunk("{\"content\":\"n.\"}"),
                chunk("{\"refusal\":\"no\"}"),
                chunk(
                    "{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"type\":\"function\","
                        + "\"function\":{\"name\":\"read\",\"arguments\":\"\"}}]}"),
                chunk("{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{}\"}}]}"),
                chunk("{}")))) {
      OpenAiChatProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"), _ -> {});
    }
    assertThat(pieces()).isEqualTo(6);
    // It was never said to be over.
    assertThat(told)
        .containsEntry("gen_ai.request.stream", "true")
        .containsEntry("gen_ai.response.id", "x")
        .containsEntry("gen_ai.response.model", "m-2")
        .containsEntry("gen_ai.response.finish_reasons", "error")
        .containsEntry("error.type", "_OTHER");
  }

  @Test
  void an_error_is_named_as_openai_names_it_or_else_by_its_status() throws Exception {
    var options = InferenceOptions.of("m");
    assertThat(
            chat(
                it -> respond(it, 429, "{\"error\":{\"code\":\"slow_down\",\"message\":\"x\"}}"),
                options))
        .isInstanceOf(Failure.class);
    assertThat(told)
        .containsEntry("error.type", "slow_down")
        .doesNotContainKey("gen_ai.response.model");
    chat(it -> respond(it, 503, "{}"), options);
    assertThat(told).containsEntry("error.type", "503");
    chat(it -> respond(it, 200, "<html>"), options);
    assertThat(told.get("error.type")).startsWith("com.openai.errors.");
  }

  @Test
  void a_refusal_that_comes_as_an_error_is_one() throws Exception {
    String body = "{\"error\":{\"code\":\"content_policy_violation\",\"message\":\"x\"}}";
    assertThat(chat(it -> respond(it, 400, body), InferenceOptions.of("m")))
        .isInstanceOf(Refusal.class);
    assertThat(told).containsEntry("error.type", "content_policy_violation");
  }

  @Test
  void responses_says_why_it_stopped() throws Exception {
    responses(it -> respond(it, 200, response("completed", "")));
    assertThat(told)
        .containsEntry("openai.api.type", "responses")
        .containsEntry("gen_ai.response.id", "r-1")
        .containsEntry("gen_ai.response.model", "m-2")
        .containsEntry("gen_ai.response.service_tier", "default")
        .containsEntry("gen_ai.response.finish_reasons", "completed")
        .containsEntry("gen_ai.usage.cache_read.input_tokens", "64")
        .containsEntry("gen_ai.usage.reasoning.output_tokens", "5")
        .doesNotContainKeys("gen_ai.usage.cache_write.input_tokens", "error.type");
    responses(it ->
        respond(
            it,
            200,
            response("incomplete", ",\"incomplete_details\":{\"reason\":\"max_output_tokens\"}")));
    assertThat(told).containsEntry("gen_ai.response.finish_reasons", "max_output_tokens");
  }

  @Test
  void responses_that_fail_say_how() throws Exception {
    responses(it ->
        respond(
            it,
            200,
            response("failed", ",\"error\":{\"code\":\"server_error\",\"message\":\"x\"}")));
    assertThat(told)
        .containsEntry("error.type", "server_error")
        .containsEntry("gen_ai.response.finish_reasons", "error");
    told.clear();
    responses(it -> respond(it, 500, "{}"));
    assertThat(told).containsEntry("error.type", "500");
  }

  @Test
  void responses_counts_the_pieces_that_say_something() throws Exception {
    String call =
        "{\"type\":\"function_call\",\"id\":\"f\",\"call_id\":\"c\",\"name\":\"read\","
            + "\"arguments\":\"\",\"status\":\"in_progress\"}";
    String thought =
        "{\"type\":\"reasoning\",\"id\":\"r\",\"summary\":[],\"encrypted_content\":\"abc\"}";
    try (var vendor =
        new FakeOpenAi(it ->
            stream(
                it,
                event("response.output_item.added", "\"output_index\":0,\"item\":" + call),
                delta("response.function_call_arguments.delta", "{}"),
                event("response.output_item.done", "\"output_index\":0,\"item\":" + call),
                event("response.output_item.done", "\"output_index\":1,\"item\":" + thought),
                delta("response.reasoning_summary_text.delta", "hmm"),
                delta("response.reasoning_text.delta", "hmm"),
                delta("response.refusal.delta", "no"),
                delta("response.output_text.delta", ""),
                delta("response.output_text.delta", "Ten."),
                event("response.completed", "\"response\":" + response("completed", ""))))) {
      OpenAiResponsesProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"), _ -> {});
    }
    assertThat(pieces()).isEqualTo(7);
    assertThat(told)
        .containsEntry("gen_ai.request.stream", "true")
        .containsEntry("gen_ai.response.finish_reasons", "completed")
        .containsKey("gen_ai.response.time_to_first_chunk");
  }

  @Test
  void a_client_that_somebody_wrote_need_not_say_where_it_goes() {
    var lent =
        (OpenAIClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {OpenAIClient.class},
                (proxy, method, _) -> method.getName().equals("withOptions") ? proxy : null);
    try (var provider = OpenAiChatProvider.of(it -> it.client(lent).observations(registry))) {
      assertThat(provider.vendor()).isEqualTo("openai");
    }
  }

  @Test
  void a_piece_that_cannot_be_measured_is_still_heard() throws Exception {
    try (var vendor =
        new FakeOpenAi(it ->
            stream(
                it,
                event("response.output_item.added", "\"output_index\":0,\"item\":7"),
                delta("response.output_text.delta", "Ten."),
                event("response.completed", "\"response\":" + response("completed", ""))))) {
      assertThat(
              OpenAiResponsesProvider.of(it -> it.client(vendor.client).observations(registry))
                  .infer(HOW_MANY, InferenceOptions.of("m"), _ -> {}))
          .isInstanceOf(Answer.class);
    }
  }
}
