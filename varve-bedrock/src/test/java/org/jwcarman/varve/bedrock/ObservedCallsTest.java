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
import static org.jwcarman.varve.bedrock.FakeBedrock.fail;
import static org.jwcarman.varve.bedrock.FakeBedrock.respond;
import static org.jwcarman.varve.bedrock.FakeBedrock.stream;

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
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;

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
      {"inputTokens":20,"outputTokens":7,"totalTokens":107,"cacheReadInputTokens":64,\
      "cacheWriteInputTokens":16}\
      """;

  private static String delta(String delta) {
    return "{\"contentBlockIndex\":0,\"delta\":%s}".formatted(delta);
  }

  private InferenceResult asked(FakeBedrock.Reply reply, InferenceOptions options)
      throws Exception {
    try (var vendor = new FakeBedrock(reply)) {
      return vendor.provider(it -> it.observations(registry)).infer(HOW_MANY, options);
    }
  }

  @Test
  void says_what_was_asked_and_what_came_back() throws Exception {
    String reply =
        """
        {"output":{"message":{"role":"assistant","content":[{"text":"Ten."}]}},\
        "stopReason":"end_turn","serviceTier":{"type":"default"},"usage":%s,\
        "metrics":{"latencyMs":1}}\
        """
            .formatted(USED);
    asked(
        it -> respond(it, 200, reply),
        InferenceOptions.of("m")
            .withMaxOutputTokens(50)
            .withProperty(BedrockProperties.TEMPERATURE, 0.7f)
            .withProperty(BedrockProperties.TOP_P, 0.9f)
            .withProperty(BedrockProperties.EFFORT, BedrockEffort.LOW)
            .withProperty(BedrockProperties.SERVICE_TIER, BedrockServiceTier.FLEX));
    assertThat(told.remove("server.port")).isNotNull();
    assertThat(told.remove("server.address")).isIn("127.0.0.1", "localhost");
    // Bedrock does not say which model it was.
    assertThat(told)
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("gen_ai.operation.name", "chat"),
                Map.entry("gen_ai.provider.name", "aws.bedrock"),
                Map.entry("gen_ai.request.model", "m"),
                Map.entry("gen_ai.request.max_tokens", "50"),
                Map.entry("gen_ai.request.temperature", "0.7"),
                Map.entry("gen_ai.request.top_p", "0.9"),
                Map.entry("gen_ai.request.reasoning.level", "low"),
                Map.entry("gen_ai.request.service_tier", "flex"),
                Map.entry("gen_ai.response.service_tier", "default"),
                Map.entry("gen_ai.response.finish_reasons", "end_turn"),
                Map.entry("gen_ai.usage.input_tokens", "100"),
                Map.entry("gen_ai.usage.output_tokens", "7"),
                Map.entry("gen_ai.usage.cache_read.input_tokens", "64"),
                Map.entry("gen_ai.usage.cache_write.input_tokens", "16")));
  }

  @Test
  void counts_the_pieces_that_say_something() throws Exception {
    try (var vendor =
        new FakeBedrock(it ->
            stream(
                it,
                "messageStart",
                "{\"role\":\"assistant\"}",
                "contentBlockDelta",
                delta("{\"reasoningContent\":{\"text\":\"hmm\"}}"),
                "contentBlockDelta",
                delta("{\"reasoningContent\":{\"signature\":\"signed\"}}"),
                "contentBlockDelta",
                delta("{\"reasoningContent\":{\"redactedContent\":\"c2lnbmVk\"}}"),
                "contentBlockDelta",
                delta("{\"text\":\"\"}"),
                "contentBlockDelta",
                delta("{\"text\":\"Ten.\"}"),
                "contentBlockStart",
                "{\"contentBlockIndex\":1,\"start\":{\"toolUse\":{\"toolUseId\":\"c\","
                    + "\"name\":\"read\"}}}",
                "contentBlockDelta",
                delta("{\"toolUse\":{\"input\":\"{}\"}}"),
                "messageStop",
                "{\"stopReason\":\"end_turn\"}",
                "metadata",
                "{\"usage\":" + USED + ",\"serviceTier\":{\"type\":\"default\"}}"))) {
      vendor
          .provider(it -> it.observations(registry))
          .infer(HOW_MANY, InferenceOptions.of("m"), _ -> {});
    }
    assertThat(pieces()).isEqualTo(5);
    assertThat(told)
        .containsEntry("gen_ai.request.stream", "true")
        .containsEntry("gen_ai.response.finish_reasons", "end_turn")
        .containsEntry("gen_ai.response.service_tier", "default")
        .containsEntry("gen_ai.usage.input_tokens", "100");
  }

  @Test
  void an_error_is_named_as_amazon_names_it() throws Exception {
    asked(it -> fail(it, 429, "ThrottlingException"), InferenceOptions.of("m"));
    assertThat(told)
        .containsEntry("error.type", "ThrottlingException")
        .containsEntry("gen_ai.response.finish_reasons", "error");
    told.clear();
    asked(it -> respond(it, 200, "<html>"), InferenceOptions.of("m"));
    assertThat(told.get("error.type")).startsWith("software.amazon.awssdk.");
  }

  @Test
  void one_that_is_interrupted_says_so() throws Exception {
    try (var vendor = new FakeBedrock(it -> respond(it, 200, "{}"))) {
      var provider = vendor.provider(it -> it.observations(registry));
      Thread.currentThread().interrupt();
      provider.infer(HOW_MANY, InferenceOptions.of("m"));
      // Nobody else should find it that way.
      assertThat(Thread.interrupted()).isTrue();
    }
    assertThat(told)
        .containsEntry("error.type", "java.lang.InterruptedException")
        .containsEntry("gen_ai.response.finish_reasons", "interrupted");
  }

  @Test
  void a_client_of_amazons_says_where_its_region_is() {
    try (var client =
        BedrockRuntimeAsyncClient.builder()
            .region(Region.EU_WEST_1)
            .credentialsProvider(AnonymousCredentialsProvider.create())
            .build()) {
      var provider = BedrockProvider.of(it -> it.client(client).observations(registry));
      // So nothing is sent.
      Thread.currentThread().interrupt();
      try {
        provider.infer(HOW_MANY, InferenceOptions.of("m"));
      } finally {
        assertThat(Thread.interrupted()).isTrue();
      }
    }
    assertThat(told)
        .containsEntry("server.address", "bedrock-runtime.eu-west-1.amazonaws.com")
        .containsEntry("server.port", "443");
  }
}
