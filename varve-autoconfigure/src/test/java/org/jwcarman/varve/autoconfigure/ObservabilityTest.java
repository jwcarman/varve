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
package org.jwcarman.varve.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.micrometer.tracing.test.simple.SimpleSpan;
import io.micrometer.tracing.test.simple.SimpleTracer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.observation.VarveMetrics;
import org.jwcarman.varve.observation.VarveTracing;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Beside what Spring Boot itself sets up. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ObservabilityTest {

  private static final String TEN =
      """
      {"id":"c-1","object":"chat.completion","created":1,"model":"m-2","choices":[{"index":0,\
      "message":{"role":"assistant","content":"Ten."},"finish_reason":"stop"}],\
      "usage":{"prompt_tokens":100,"completion_tokens":7,"total_tokens":107}}\
      """;

  private final SimpleTracer tracer = new SimpleTracer();
  private HttpServer server;
  private ApplicationContextRunner app;

  @BeforeEach
  void begin() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            byte[] bytes = TEN.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
    server.start();
    app =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    VarveAutoConfiguration.class,
                    VarveMetricsAutoConfiguration.class,
                    VarveTracingAutoConfiguration.class,
                    ObservationAutoConfiguration.class,
                    MetricsAutoConfiguration.class,
                    CompositeMeterRegistryAutoConfiguration.class,
                    SimpleMetricsExportAutoConfiguration.class,
                    MicrometerTracingAutoConfiguration.class))
            .withPropertyValues(
                "varve.providers.lmstudio.enabled=true",
                "varve.providers.lmstudio.base-url=http://127.0.0.1:"
                    + server.getAddress().getPort()
                    + "/v1");
  }

  @AfterEach
  void end() {
    server.stop(0);
  }

  private static void ask(InferenceProvider provider) {
    provider.infer(InferenceContext.of("Count.", "How many?"), InferenceOptions.of("m"));
  }

  @Test
  void a_call_is_counted_and_traced_by_varve_and_the_rest_by_spring_boot() {
    app.withBean(Tracer.class, () -> tracer)
        .withBean(Propagator.class, () -> Propagator.NOOP)
        .run(it -> {
          ask(it.getBean(InferenceProvider.class));
          Observation.start("other", it.getBean(ObservationRegistry.class)).stop();
          assertThat(it.getBean(MeterRegistry.class).getMeters())
              .extracting(Meter::getId)
              .extracting(Meter.Id::getName)
              .contains(
                  "gen_ai.client.inference.duration",
                  "gen_ai.client.inference.operation.input_tokens",
                  "gen_ai.client.inference.usage.output_tokens",
                  "other")
              // Which Spring Boot's would have made.
              .doesNotContain("gen_ai.client.inference.duration.active");
          assertThat(tracer.getSpans())
              .extracting(SimpleSpan::getName)
              .containsExactly("chat m", "other");
          assertThat(tracer.getSpans().getFirst().getTags())
              .containsEntry("gen_ai.usage.input_tokens", "100")
              .containsEntry("gen_ai.response.model", "m-2");
        });
  }

  @Test
  void there_need_not_be_any_tracing() {
    app.withClassLoader(new FilteredClassLoader(Tracer.class))
        .run(it -> {
          assertThat(it).hasSingleBean(VarveMetrics.class).doesNotHaveBean(VarveTracing.class);
          ask(it.getBean(InferenceProvider.class));
          assertThat(
                  it.getBean(MeterRegistry.class).get("gen_ai.client.inference.duration").timer())
              .extracting(Timer::count)
              .isEqualTo(1L);
        });
  }

  @Test
  void an_application_may_have_its_own() {
    app.withBean("mine", VarveMetrics.class, () -> new VarveMetrics(new SimpleMeterRegistry()))
        .run(it -> assertThat(it).hasSingleBean(VarveMetrics.class).hasBean("mine"));
  }
}
