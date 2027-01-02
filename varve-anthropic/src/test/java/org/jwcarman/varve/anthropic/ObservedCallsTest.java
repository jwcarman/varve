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
import static org.jwcarman.varve.anthropic.FakeAnthropic.respond;
import static org.jwcarman.varve.anthropic.FakeAnthropic.stream;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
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

  private static final String USED =
      """
      {"input_tokens":20,"cache_read_input_tokens":64,"cache_creation_input_tokens":16,\
      "output_tokens":7,"service_tier":"standard"}\
      """;

  private static String message(String reason, String content) {
    return """
    {"id":"msg-1","type":"message","role":"assistant","model":"m-2","content":[%s],\
    "stop_reason":%s,"stop_sequence":null,"usage":%s}\
    """
        .formatted(content, reason, USED);
  }

  private static String start(int index, String block) {
    return "{\"type\":\"content_block_start\",\"index\":%d,\"content_block\":%s}"
        .formatted(index, block);
  }

  private static String delta(int index, String delta) {
    return "{\"type\":\"content_block_delta\",\"index\":%d,\"delta\":%s}".formatted(index, delta);
  }

  private static String stop(int index) {
    return "{\"type\":\"content_block_stop\",\"index\":%d}".formatted(index);
  }

  private InferenceResult asked(FakeAnthropic.Reply reply, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeAnthropic(reply)) {
      return AnthropicProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, options);
    }
  }

  @Test
  void says_what_was_asked_and_what_came_back() throws Exception {
    asked(
        it -> respond(it, 200, message("\"end_turn\"", "{\"type\":\"text\",\"text\":\"Ten.\"}")),
        InferenceOptions.of("m")
            .withProperty(AnthropicProperties.EFFORT, AnthropicEffort.LOW)
            .withProperty(AnthropicProperties.SERVICE_TIER, AnthropicServiceTier.STANDARD_ONLY));
    assertThat(told.remove("server.port")).isNotNull();
    assertThat(told.remove("server.address")).isIn("127.0.0.1", "localhost");
    assertThat(told)
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("gen_ai.operation.name", "chat"),
                Map.entry("gen_ai.provider.name", "anthropic"),
                Map.entry("gen_ai.request.model", "m"),
                // What was sent, though nobody asked for a limit.
                Map.entry("gen_ai.request.max_tokens", "16000"),
                Map.entry("gen_ai.request.reasoning.level", "low"),
                Map.entry("gen_ai.request.service_tier", "standard_only"),
                Map.entry("gen_ai.response.id", "msg-1"),
                Map.entry("gen_ai.response.model", "m-2"),
                Map.entry("gen_ai.response.service_tier", "standard"),
                Map.entry("gen_ai.response.finish_reasons", "end_turn"),
                Map.entry("gen_ai.usage.input_tokens", "100"),
                Map.entry("gen_ai.usage.output_tokens", "7"),
                Map.entry("gen_ai.usage.cache_read.input_tokens", "64"),
                Map.entry("gen_ai.usage.cache_write.input_tokens", "16")));
  }

  @Test
  void counts_the_pieces_that_say_something() throws Exception {
    try (var vendor =
        new FakeAnthropic(it ->
            stream(
                it,
                "{\"type\":\"message_start\",\"message\":" + message("null", "") + "}",
                start(0, "{\"type\":\"text\",\"text\":\"\"}"),
                delta(0, "{\"type\":\"text_delta\",\"text\":\"Ten.\"}"),
                stop(0),
                start(1, "{\"type\":\"redacted_thinking\",\"data\":\"abc\"}"),
                stop(1),
                start(2, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}"),
                delta(2, "{\"type\":\"thinking_delta\",\"thinking\":\"hmm\"}"),
                delta(2, "{\"type\":\"signature_delta\",\"signature\":\"signed\"}"),
                stop(2),
                start(3, "{\"type\":\"tool_use\",\"id\":\"c\",\"name\":\"read\",\"input\":{}}"),
                delta(3, "{\"type\":\"input_json_delta\",\"partial_json\":\"{}\"}"),
                stop(3)))) {
      AnthropicProvider.of(it -> it.client(vendor.client).observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"), _ -> {});
    }
    assertThat(pieces()).isEqualTo(5);
    // It was never said to be over.
    assertThat(told)
        .containsEntry("gen_ai.request.stream", "true")
        .containsEntry("gen_ai.response.id", "msg-1")
        .containsEntry("gen_ai.response.model", "m-2")
        .containsEntry("gen_ai.response.finish_reasons", "error")
        .containsEntry("gen_ai.usage.input_tokens", "100");
  }

  @Test
  void an_error_is_named_as_anthropic_names_it_or_else_by_its_status() throws Exception {
    var options = InferenceOptions.of("m");
    asked(
        it ->
            respond(
                it,
                529,
                "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"x\"}}"),
        options);
    assertThat(told).containsEntry("error.type", "overloaded_error");
    asked(it -> respond(it, 503, "{}"), options);
    assertThat(told).containsEntry("error.type", "503");
    asked(it -> respond(it, 200, "<html>"), options);
    assertThat(told.get("error.type")).startsWith("com.anthropic.errors.");
  }

  @Test
  void a_model_that_would_not_is_no_error() throws Exception {
    asked(it -> respond(it, 200, message("\"refusal\"", "")), InferenceOptions.of("m"));
    assertThat(told)
        .containsEntry("gen_ai.response.finish_reasons", "refusal")
        .doesNotContainKey("error.type");
  }
}
