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
import static org.jwcarman.varve.gemini.FakeGemini.respond;
import static org.jwcarman.varve.gemini.FakeGemini.stream;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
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

  private static final String USED =
      """
      {"total_input_tokens":100,"total_cached_tokens":64,"total_output_tokens":2,\
      "total_thought_tokens":5,"total_tool_use_tokens":0,"total_tokens":107}\
      """;

  private static String reply(String more) {
    return """
    {"id":"v1_x","object":"interaction","status":"completed","created":"2026-12-29T00:00:00Z",\
    "updated":"2026-12-29T00:00:00Z","model":"m-2","service_tier":"standard",\
    "steps":[{"type":"model_output","content":[{"type":"text","text":"Ten."}]}],\
    "usage":%s%s}\
    """
        .formatted(USED, more);
  }

  private static String start(String step) {
    return "{\"index\":0,\"step\":%s,\"event_type\":\"step.start\"}".formatted(step);
  }

  private static String delta(String delta) {
    return "{\"index\":0,\"delta\":%s,\"event_type\":\"step.delta\"}".formatted(delta);
  }

  private InferenceResult asked(FakeGemini.Reply reply, InferenceOptions options) throws Exception {
    try (var vendor = new FakeGemini(reply);
        var provider = provider(vendor)) {
      return provider.infer(HOW_MANY, options);
    }
  }

  private InferenceResult listened(String... pieces) throws Exception {
    try (var vendor = new FakeGemini(it -> stream(it, pieces));
        var provider = provider(vendor)) {
      return provider.infer(HOW_MANY, InferenceOptions.of("m"), _ -> {});
    }
  }

  private GeminiProvider provider(FakeGemini vendor) {
    return GeminiProvider.of(it -> it.apiKey("k").baseUrl(vendor.url).observations(registry));
  }

  @Test
  void says_what_was_asked_and_what_came_back() throws Exception {
    asked(
        it -> respond(it, 200, reply("")),
        InferenceOptions.of("m")
            .withProperty(GeminiProperties.THINKING_LEVEL, GeminiThinkingLevel.LOW)
            .withProperty(GeminiProperties.SERVICE_TIER, GeminiServiceTier.FLEX));
    assertThat(told.remove("server.port")).isNotNull();
    assertThat(told.remove("server.address")).isIn("127.0.0.1", "localhost");
    assertThat(told)
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("gen_ai.operation.name", "chat"),
                Map.entry("gen_ai.provider.name", "gcp.gemini"),
                Map.entry("gen_ai.request.model", "m"),
                Map.entry("gen_ai.request.reasoning.level", "low"),
                Map.entry("gen_ai.request.service_tier", "flex"),
                Map.entry("gen_ai.response.id", "v1_x"),
                Map.entry("gen_ai.response.model", "m-2"),
                Map.entry("gen_ai.response.service_tier", "standard"),
                Map.entry("gen_ai.response.finish_reasons", "completed"),
                Map.entry("gen_ai.usage.input_tokens", "100"),
                Map.entry("gen_ai.usage.output_tokens", "7"),
                Map.entry("gen_ai.usage.cache_read.input_tokens", "64"),
                Map.entry("gen_ai.usage.reasoning.output_tokens", "5")));
  }

  @Test
  void counts_the_pieces_that_say_something() throws Exception {
    listened(
        "{\"interaction\":{\"object\":\"interaction\",\"model\":\"m-2\"},"
            + "\"event_type\":\"interaction.created\"}",
        start("{\"type\":\"thought\",\"summary\":[{\"type\":\"text\",\"text\":\"hmm\"}]}"),
        delta("{\"type\":\"thought_summary\",\"content\":{\"type\":\"text\",\"text\":\"hm\"}}"),
        delta("{\"type\":\"thought_signature\",\"signature\":\"c2lnbmVk\"}"),
        start("{\"type\":\"function_call\",\"id\":\"c\",\"name\":\"read\",\"arguments\":{}}"),
        delta("{\"type\":\"arguments_delta\",\"arguments\":\"{}\"}"),
        start("{\"type\":\"model_output\"}"),
        delta("{\"type\":\"text\",\"text\":\"Ten.\"}"),
        delta("{\"type\":\"text\",\"text\":\"\"}"));
    assertThat(pieces()).isEqualTo(5);
    // It was never said to be over.
    assertThat(told)
        .containsEntry("gen_ai.request.stream", "true")
        .containsEntry("gen_ai.response.model", "m-2")
        .containsEntry("gen_ai.response.finish_reasons", "error")
        .containsEntry("error.type", "_OTHER");
  }

  @Test
  void an_error_is_named_as_google_names_it() throws Exception {
    asked(
        it ->
            respond(it, 429, "{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"why\"}}"),
        InferenceOptions.of("m"));
    assertThat(told).containsEntry("error.type", "rate_limit_exceeded");
    listened("{\"error\":{\"code\":\"api_error\",\"message\":\"why\"},\"event_type\":\"error\"}");
    assertThat(told).containsEntry("error.type", "api_error");
  }

  @Test
  void a_model_that_would_not_is_no_error() throws Exception {
    var result =
        listened("{\"error\":{\"code\":\"safety\",\"message\":\"why\"},\"event_type\":\"error\"}");
    assertThat(result).isInstanceOf(Refusal.class);
    assertThat(told)
        .containsEntry("gen_ai.response.finish_reasons", "safety")
        .doesNotContainKey("error.type");
  }

  @Test
  void a_client_of_googles_does_not_say_where_it_goes() throws Exception {
    try (var vendor = new FakeGemini(it -> respond(it, 500, "{}"));
        var client =
            Client.builder()
                .apiKey("k")
                .httpOptions(
                    HttpOptions.builder()
                        .baseUrl(vendor.url)
                        .retryOptions(HttpRetryOptions.builder().attempts(1).build())
                        .build())
                .build()) {
      GeminiProvider.of(it -> it.client(client).observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"));
    }
    assertThat(told).containsKey("error.type").doesNotContainKey("server.address");
  }
}
