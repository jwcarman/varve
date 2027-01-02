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
package org.jwcarman.varve.observation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.common.KeyValue;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler.FirstMatchingCompositeObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Usage;

/** What OpenTelemetry and Prometheus really get. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ObservationTest {

  private static final Usage USAGE =
      new Usage(
          "m-2",
          OptionalInt.of(100),
          OptionalInt.of(7),
          OptionalInt.of(64),
          OptionalInt.of(0),
          OptionalInt.empty());
  private static final InferenceResult TEN = new Answer(List.of(new Text("Ten.")), USAGE);
  private static final ToolCall CALL = new ToolCall("call-1", "read", "{\"page\":\"secret\"}");

  private final List<SpanData> spans = new CopyOnWriteArrayList<>();
  private final PrometheusMeterRegistry meters =
      new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
  private final ObservationRegistry registry = ObservationRegistry.create();

  ObservationTest() {
    var provider = SdkTracerProvider.builder().addSpanProcessor(new Ended(spans)).build();
    var otel = provider.get("varve");
    var tracer = new OtelTracer(otel, new OtelCurrentTraceContext(), _ -> {});
    registry
        .observationConfig()
        .observationHandler(
            new FirstMatchingCompositeObservationHandler(
                new VarveTracing(tracer, new OtelPropagator(ContextPropagators.noop(), otel)),
                new DefaultTracingObservationHandler(tracer)))
        .observationHandler(
            new FirstMatchingCompositeObservationHandler(
                new VarveMetrics(meters), DefaultMeterObservationHandler.builder(meters).build()));
  }

  private record Ended(List<SpanData> spans) implements SpanProcessor {

    @Override
    public void onStart(Context parent, ReadWriteSpan span) {
      // Only its end matters.
    }

    @Override
    public boolean isStartRequired() {
      return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
      spans.add(span.toSpanData());
    }

    @Override
    public boolean isEndRequired() {
      return true;
    }
  }

  private static InferenceObservation asking() {
    return new InferenceObservation("openai", InferenceOptions.of("m"));
  }

  private SpanData span() {
    assertThat(spans).hasSize(1);
    return spans.getFirst();
  }

  private String text(String name) {
    return span().getAttributes().get(AttributeKey.stringKey(name));
  }

  private Long number(String name) {
    return span().getAttributes().get(AttributeKey.longKey(name));
  }

  private List<String> finishReasons() {
    return span()
        .getAttributes()
        .get(AttributeKey.stringArrayKey("gen_ai.response.finish_reasons"));
  }

  /** As Prometheus reads it, without the buckets. */
  private List<String> samples(String prefix) {
    return meters
        .scrape()
        .lines()
        .filter(it -> it.startsWith(prefix) && !it.contains("_bucket{") && !it.contains("_max{"))
        .toList();
  }

  @Nested
  class A_model_call {

    @Test
    void is_a_client_span_whose_values_are_what_they_are() {
      var options =
          InferenceOptions.of("m").withMaxOutputTokens(50).withAnswerSchema(new Schema("{}"));
      var call =
          new InferenceObservation("openai", options)
              .server("https://api.openai.com/v1")
              .reasoningLevel("low")
              .requestedServiceTier("auto")
              .temperature(0.5)
              .topP(0.25)
              .vendorAttribute("openai.api.type", "responses");
      var result =
          call.observe(
              registry,
              () -> {
                call.responseId("resp-1");
                call.responseModel("m-2");
                call.responseServiceTier("default");
                call.finishReason("stop");
                return TEN;
              });
      assertThat(result).isSameAs(TEN);
      assertThat(span().getName()).isEqualTo("chat m");
      assertThat(span().getKind()).isEqualTo(SpanKind.CLIENT);
      assertThat(span().getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
      assertThat(span().getAttributes().asMap())
          .hasSize(19)
          .containsEntry(AttributeKey.stringKey("gen_ai.operation.name"), "chat")
          .containsEntry(AttributeKey.stringKey("gen_ai.provider.name"), "openai")
          .containsEntry(AttributeKey.stringKey("gen_ai.request.model"), "m")
          .containsEntry(AttributeKey.stringKey("server.address"), "api.openai.com")
          .containsEntry(AttributeKey.longKey("server.port"), 443L)
          .containsEntry(AttributeKey.longKey("gen_ai.request.max_tokens"), 50L)
          .containsEntry(AttributeKey.stringKey("gen_ai.output.type"), "json")
          .containsEntry(AttributeKey.stringKey("gen_ai.request.reasoning.level"), "low")
          .containsEntry(AttributeKey.stringKey("gen_ai.request.service_tier"), "auto")
          .containsEntry(AttributeKey.doubleKey("gen_ai.request.temperature"), 0.5)
          .containsEntry(AttributeKey.doubleKey("gen_ai.request.top_p"), 0.25)
          .containsEntry(AttributeKey.stringKey("openai.api.type"), "responses")
          .containsEntry(AttributeKey.stringKey("gen_ai.response.id"), "resp-1")
          .containsEntry(AttributeKey.stringKey("gen_ai.response.model"), "m-2")
          .containsEntry(AttributeKey.stringKey("gen_ai.response.service_tier"), "default")
          .containsEntry(
              AttributeKey.stringArrayKey("gen_ai.response.finish_reasons"), List.of("stop"))
          .containsEntry(AttributeKey.longKey("gen_ai.usage.input_tokens"), 100L)
          .containsEntry(AttributeKey.longKey("gen_ai.usage.output_tokens"), 7L)
          .containsEntry(AttributeKey.longKey("gen_ai.usage.cache_read.input_tokens"), 64L);
    }

    @Test
    void is_counted_under_the_names_a_dashboard_for_the_conventions_looks_for() {
      var call = asking();
      call.observe(registry, () -> TEN);
      String tags =
          "{gen_ai_operation_name=\"chat\",gen_ai_provider_name=\"openai\",gen_ai_request_model=\"m\"";
      String split = tags + ",gen_ai_token_modality=\"unknown\"}";
      assertThat(samples("gen_ai_client_inference_duration"))
          .contains("gen_ai_client_inference_duration_seconds_count" + tags + "} 1");
      assertThat(samples("gen_ai_client_inference_operation"))
          .containsExactlyInAnyOrder(
              "gen_ai_client_inference_operation_input_tokens_count" + tags + "} 1",
              "gen_ai_client_inference_operation_input_tokens_sum" + tags + "} 100.0",
              "gen_ai_client_inference_operation_output_tokens_count" + tags + "} 1",
              "gen_ai_client_inference_operation_output_tokens_sum" + tags + "} 7.0");
      assertThat(samples("gen_ai_client_inference_usage"))
          .containsExactlyInAnyOrder(
              "gen_ai_client_inference_usage_input_tokens_total" + split + " 100.0",
              "gen_ai_client_inference_usage_output_tokens_total" + split + " 7.0",
              "gen_ai_client_inference_usage_cache_read_input_tokens_total" + split + " 64.0");
    }

    @Test
    void has_the_buckets_of_the_conventions() {
      asking().observe(registry, () -> TEN);
      assertThat(
              meters
                  .scrape()
                  .lines()
                  .filter(it -> it.startsWith("gen_ai_client_inference_duration_seconds_bucket")))
          .extracting(it -> it.split("le=\"", 2)[1].split("\"", 2)[0])
          .containsExactly(
              "0.01", "0.025", "0.05", "0.1", "0.25", "0.5", "1.0", "2.5", "5.0", "10.0", "30.0",
              "60.0", "+Inf");
      assertThat(meters.scrape()).contains("le=\"6.7108864E7\"");
    }

    @Test
    void that_succeeds_and_one_that_fails_are_both_counted() {
      asking().observe(registry, () -> TEN);
      var failing = asking();
      failing.observe(
          registry,
          () -> {
            failing.errorType("rate_limit_exceeded");
            return new Failure(Kind.TRANSIENT, "Slow down.", Usage.unreported("m"));
          });
      assertThat(samples("gen_ai_client_inference_duration_seconds_count"))
          .hasSize(2)
          .anyMatch(it -> it.contains("error_type=\"rate_limit_exceeded\""))
          .anyMatch(it -> !it.contains("error"));
    }

    @Test
    void reports_its_pieces_only_if_there_were_any() {
      var whole = asking();
      whole.observe(registry, () -> TEN);
      assertThat(samples("gen_ai_client_inference_time")).isEmpty();
      spans.clear();
      var streamed = asking().streamed();
      streamed.observe(
          registry,
          () -> {
            streamed.chunk();
            streamed.chunk();
            streamed.chunk();
            return TEN;
          });
      assertThat(samples("gen_ai_client_inference_time"))
          .anyMatch(it -> it.contains("time_to_first_chunk_seconds_count{") && it.endsWith("} 1"))
          .anyMatch(
              it -> it.contains("time_per_output_chunk_seconds_count{") && it.endsWith("} 2"));
      var attributes = span().getAttributes();
      assertThat(attributes.get(AttributeKey.booleanKey("gen_ai.request.stream"))).isTrue();
      assertThat(attributes.get(AttributeKey.doubleKey("gen_ai.response.time_to_first_chunk")))
          .isBetween(0.0, 10.0);
    }

    @Test
    void has_no_server_if_the_url_does_not_say() {
      for (String url : List.of("", "not a url", "/v1", "ftp://models.example.com")) {
        asking().server(url).observe(registry, () -> TEN);
      }
      assertThat(spans)
          .hasSize(4)
          .allSatisfy(it ->
              assertThat(it.getAttributes().get(AttributeKey.stringKey("server.address")))
                  .isNull());
      spans.clear();
      asking().server("http://localhost:1234/v1").observe(registry, () -> TEN);
      assertThat(number("server.port")).isEqualTo(1234);
      spans.clear();
      asking().server("http://localhost/v1").observe(registry, () -> TEN);
      assertThat(number("server.port")).isEqualTo(80);
    }

    @Test
    void is_the_parent_of_what_happens_during_it() {
      asking()
          .observe(
              registry,
              () -> {
                Observation.start("http", registry).stop();
                return TEN;
              });
      assertThat(spans).hasSize(2);
      assertThat(spans.getFirst().getParentSpanId()).isEqualTo(spans.getLast().getSpanId());
    }

    @Test
    void can_be_told_more_by_the_application() {
      registry
          .observationConfig()
          .observationFilter(
              it -> it.addLowCardinalityKeyValue(KeyValue.of("gen_ai.agent.name", "Clerk")));
      asking().observe(registry, () -> TEN);
      assertThat(text("gen_ai.agent.name")).isEqualTo("Clerk");
      assertThat(samples("gen_ai_client_inference_usage_input"))
          .singleElement()
          .asString()
          .contains("gen_ai_agent_name=\"Clerk\"");
    }

    @Test
    void costs_nothing_to_get_right_without_a_registry() {
      assertThat(asking().observe(ObservationRegistry.NOOP, () -> TEN)).isSameAs(TEN);
      assertThat(spans).isEmpty();
    }
  }

  @Nested
  class When_a_model_call_goes_wrong {

    private void observed(Consumer<InferenceObservation> during, InferenceResult result) {
      var call = asking();
      call.observe(
          registry,
          () -> {
            during.accept(call);
            return result;
          });
    }

    @Test
    void the_span_says_so() {
      observed(
          it -> it.errorType("429"),
          new Failure(Kind.TRANSIENT, "Slow down.", Usage.unreported("m")));
      assertThat(span().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
      assertThat(span().getStatus().getDescription()).isEqualTo("Slow down.");
      assertThat(text("error.type")).isEqualTo("429");
      assertThat(finishReasons()).containsExactly("error");
      assertThat(samples("gen_ai_client_inference_usage")).isEmpty();
      assertThat(number("gen_ai.usage.input_tokens")).isNull();
    }

    @Test
    void and_nobody_knows_what_kind_of_thing_it_was() {
      observed(
          it -> it.finishReason("length"),
          new Failure(Kind.PERMANENT, "it ran out of room", USAGE));
      assertThat(text("error.type")).isEqualTo("_OTHER");
      assertThat(finishReasons()).containsExactly("length");
    }

    @Test
    void and_something_is_thrown_it_is_still_thrown() {
      var call = asking();
      var broken = new IllegalStateException("the listener broke");
      assertThatThrownBy(() ->
              call.observe(
                  registry,
                  () -> {
                    throw broken;
                  }))
          .isSameAs(broken);
      assertThat(text("error.type")).isEqualTo("java.lang.IllegalStateException");
      assertThat(samples("gen_ai_client_inference_duration_seconds_count")).hasSize(1);
    }

    @Test
    void a_refusal_is_an_error_only_if_the_vendor_sent_one() {
      var refusal = new Refusal("no", USAGE);
      observed(it -> it.finishReason("content_filter"), refusal);
      assertThat(span().getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
      assertThat(text("error.type")).isNull();
      spans.clear();
      observed(it -> it.errorType("content_policy_violation"), refusal);
      assertThat(span().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
    }
  }

  @Nested
  class A_tool_call {

    private final ToolDescriptor read =
        new ToolDescriptor("read", "Reads a page.", new Schema("{}"));

    @Test
    void has_a_span_and_a_time_but_not_what_was_asked() {
      new ToolObservation(read, CALL).observe(registry, () -> ToolResult.of(CALL, "private"));
      assertThat(span().getName()).isEqualTo("execute_tool read");
      assertThat(span().getKind()).isEqualTo(SpanKind.INTERNAL);
      assertThat(span().getAttributes().asMap())
          .hasSize(5)
          .containsEntry(AttributeKey.stringKey("gen_ai.operation.name"), "execute_tool")
          .containsEntry(AttributeKey.stringKey("gen_ai.tool.name"), "read")
          .containsEntry(AttributeKey.stringKey("gen_ai.tool.type"), "function")
          .containsEntry(AttributeKey.stringKey("gen_ai.tool.call.id"), "call-1")
          .containsEntry(AttributeKey.stringKey("gen_ai.tool.description"), "Reads a page.");
      assertThat(samples("gen_ai_execute_tool_duration_seconds_count"))
          .containsExactly(
              "gen_ai_execute_tool_duration_seconds_count"
                  + "{gen_ai_tool_name=\"read\",gen_ai_tool_type=\"function\"} 1");
    }

    @Test
    void that_fails_says_so_without_saying_why() {
      new ToolObservation(read, CALL)
          .observe(registry, () -> ToolResult.failed(CALL, "No page called secret."));
      assertThat(span().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
      assertThat(text("error.type")).isEqualTo("_OTHER");
      assertThat(span().toString()).doesNotContain("secret");
    }
  }

  @Test
  void leaves_what_is_not_varves_to_micrometer() {
    Observation.start("other", registry).stop();
    assertThat(span().getName()).isEqualTo("other");
    assertThat(samples("other_seconds_count")).hasSize(1);
  }
}
