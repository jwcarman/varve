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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.anthropic.AnthropicProvider;
import org.jwcarman.varve.bedrock.BedrockProvider;
import org.jwcarman.varve.gemini.GeminiProvider;
import org.jwcarman.varve.openai.OpenAiChatProvider;
import org.jwcarman.varve.openai.OpenAiResponsesProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class VarveAutoConfigurationTest {

  private final ApplicationContextRunner app =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(VarveAutoConfiguration.class));

  private static Map<String, InferenceProvider> providers(ApplicationContext context) {
    return context.getBeansOfType(InferenceProvider.class);
  }

  @Test
  void there_is_nothing_unless_something_is_said() {
    app.run(it -> assertThat(it).hasNotFailed().doesNotHaveBean(InferenceProvider.class));
  }

  @Test
  void several_can_be_there_at_once_and_a_key_is_enough() {
    app.withPropertyValues(
            "openai.api-key=k",
            "anthropic.api-key=k",
            "xai.api-key=k",
            "groq.api-key= ",
            "varve.providers.lmstudio.enabled=true")
        .run(it -> {
          assertThat(providers(it)).containsOnlyKeys("openai", "anthropic", "xai", "lmstudio");
          assertThat(it.getBean("openai")).isInstanceOf(OpenAiResponsesProvider.class);
          assertThat(it.getBean("anthropic")).isInstanceOf(AnthropicProvider.class);
          assertThat(it.getBean("xai", InferenceProvider.class).vendor()).isEqualTo("x_ai");
        });
  }

  @Test
  void every_preset_can_be_built() {
    var values =
        Preset.ALL.stream()
            .flatMap(it ->
                it.keyProperty().isPresent()
                    ? Stream.of(it.keyProperty().get() + "=k")
                    : Stream.of("varve.providers." + it.id() + ".enabled=true"))
            .toArray(String[]::new);
    app.withPropertyValues(values)
        .withPropertyValues("varve.providers.bedrock.region=us-east-1")
        .run(it -> {
          assertThat(providers(it)).hasSize(Preset.ALL.size());
          for (Preset preset : Preset.ALL) {
            assertThat(it.getBean(preset.id(), InferenceProvider.class).vendor())
                .isEqualTo(preset.vendor());
          }
        });
  }

  @Test
  void the_same_vendor_can_be_there_twice_on_different_wires() {
    app.withPropertyValues(
            "openai.api-key=k",
            "varve.providers.older.wire=openai-chat",
            "varve.providers.older.base-url=https://api.openai.com/v1",
            "varve.providers.older.api-key=k",
            "varve.providers.older.properties.openai.reasoning.effort=none")
        .run(it -> {
          assertThat(providers(it)).containsOnlyKeys("openai", "older");
          assertThat(it.getBean("older")).isInstanceOf(OpenAiChatProvider.class);
        });
  }

  @Test
  void a_preset_can_be_told_to_use_another_wire() {
    app.withPropertyValues("openai.api-key=k", "varve.providers.openai.wire=openai-chat")
        .run(it -> assertThat(it.getBean("openai")).isInstanceOf(OpenAiChatProvider.class));
  }

  @Test
  void gemini_needs_only_a_key() {
    app.withPropertyValues("gemini.api-key=k")
        .run(it -> {
          assertThat(providers(it)).containsOnlyKeys("gemini");
          assertThat(it.getBean("gemini")).isInstanceOf(GeminiProvider.class);
        });
  }

  @Test
  void bedrock_must_be_turned_on_and_may_be_there_once_for_each_region() {
    app.withPropertyValues("varve.providers.bedrock.region=us-east-1")
        .run(it -> assertThat(providers(it)).isEmpty());
    app.withPropertyValues(
            "varve.providers.bedrock.enabled=true",
            "varve.providers.bedrock.region=us-east-1",
            "varve.providers.europe.wire=bedrock",
            "varve.providers.europe.region=eu-west-1",
            "varve.providers.europe.api-key=k",
            "varve.providers.europe.properties.bedrock.serviceTier=flex")
        .run(it -> {
          assertThat(providers(it)).containsOnlyKeys("bedrock", "europe");
          assertThat(it.getBean("europe")).isInstanceOf(BedrockProvider.class);
        });
    app.withPropertyValues("varve.providers.europe.wire=bedrock")
        .run(it -> assertThat(it).getFailure().hasMessageContaining("europe.region is needed"));
    app.withPropertyValues("openai.api-key=k", "varve.providers.openai.region=us-east-1")
        .run(it ->
            assertThat(it).getFailure().rootCause().hasMessageContaining("region is only for"));
  }

  @Test
  void bedrock_finds_out_by_itself_who_asks_but_not_where() throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            received.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(400, -1);
          }
        });
    server.start();
    System.setProperty("aws.accessKeyId", "nobody");
    System.setProperty("aws.secretAccessKey", "nothing");
    try {
      app.withPropertyValues(
              "varve.providers.bedrock.enabled=true",
              "varve.providers.bedrock.region=eu-west-1",
              "varve.providers.bedrock.base-url=http://127.0.0.1:" + server.getAddress().getPort())
          .run(it ->
              it.getBean("bedrock", InferenceProvider.class)
                  .infer(InferenceContext.of("Be brief.", "hi"), InferenceOptions.of("m")));
      assertThat(received)
          .singleElement()
          .asString()
          .contains("Credential=nobody/", "/eu-west-1/bedrock/");
    } finally {
      System.clearProperty("aws.accessKeyId");
      System.clearProperty("aws.secretAccessKey");
      server.stop(0);
    }
  }

  @Test
  void what_was_said_of_gemini_and_bedrock_is_what_is_sent() throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            var headers = exchange.getRequestHeaders();
            received.add(
                headers.getFirst("Authorization")
                    + " "
                    + headers.getFirst("x-goog-api-key")
                    + " "
                    + exchange.getRequestURI()
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(400, -1);
          }
        });
    server.start();
    String url = "http://127.0.0.1:" + server.getAddress().getPort();
    try {
      app.withPropertyValues(
              "gemini.api-key=k1",
              "varve.providers.gemini.base-url=" + url,
              "varve.providers.gemini.properties.gemini.service_tier=flex",
              "varve.providers.bedrock.enabled=true",
              "varve.providers.bedrock.region=us-east-1",
              "varve.providers.bedrock.api-key=k2",
              "varve.providers.bedrock.base-url=" + url,
              "varve.providers.bedrock.properties.bedrock.serviceTier=flex")
          .run(it -> {
            for (String id : List.of("gemini", "bedrock")) {
              it.getBean(id, InferenceProvider.class)
                  .infer(InferenceContext.of("Be brief.", "hi"), InferenceOptions.of("m"));
            }
          });
      assertThat(received).hasSize(2);
      assertThat(received.getFirst()).contains(" k1 ", "interactions", "flex");
      assertThat(received.getLast())
          .startsWith("Bearer k2")
          .contains("/model/m/converse", "\"serviceTier\":{\"type\":\"flex\"}");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void off_is_off_even_with_a_key() {
    app.withPropertyValues("openai.api-key=k", "varve.providers.openai.enabled=false")
        .run(it -> assertThat(providers(it)).isEmpty());
  }

  @Test
  void one_that_is_enabled_without_a_key_says_what_to_set(CapturedOutput output) {
    app.withPropertyValues("varve.providers.xai.enabled=true")
        .run(it -> assertThat(providers(it)).isEmpty());
    assertThat(output).contains("WARN").contains("Set xai.api-key");
  }

  @Test
  void one_of_its_own_must_say_how_to_reach_it() {
    app.withPropertyValues("varve.providers.opnai.api-key=k")
        .run(it ->
            assertThat(it)
                .getFailure()
                .hasMessage("varve.providers.opnai.wire is needed, as opnai is not a preset."));
    app.withPropertyValues("varve.providers.mine.wire=anthropic")
        .run(it -> assertThat(it).getFailure().hasMessageContaining("mine.base-url"));
    app.withPropertyValues(
            "varve.providers.mine.wire=anthropic", "varve.providers.mine.base-url=http://x")
        .run(it -> assertThat(it).getFailure().hasMessageContaining("mine.api-key"));
    app.withPropertyValues("varve.providers.mine.wire=smoke-signals")
        .run(it -> assertThat(it).getFailure().rootCause().hasMessageContaining("smoke-signals"));
  }

  @Test
  void what_is_wrong_is_found_while_starting() {
    app.withPropertyValues(
            "anthropic.api-key=k", "varve.providers.anthropic.properties.anthropic.effort=heroic")
        .run(it ->
            assertThat(it).getFailure().hasStackTraceContaining("anthropic.effort must be one of"));
    app.withPropertyValues(
            "anthropic.api-key=k", "varve.providers.anthropic.properties.openai.tools.strict=true")
        .run(it ->
            assertThat(it).getFailure().rootCause().hasMessageContaining("openai.tools.strict"));
    app.withPropertyValues(
            "anthropic.api-key=k", "varve.providers.anthropic.shape-in-instructions=true")
        .run(it ->
            assertThat(it).getFailure().rootCause().hasMessageContaining("shape-in-instructions"));
  }

  @Test
  void one_that_an_application_makes_itself_is_beside_the_others() {
    InferenceProvider own = OpenAiChatProvider.of(it -> it.apiKey("k").vendor("mine"));
    app.withPropertyValues("openai.api-key=k")
        .withBean("mine", InferenceProvider.class, () -> own)
        .run(it -> assertThat(providers(it)).containsOnlyKeys("openai", "mine"));
    app.withPropertyValues("openai.api-key=k")
        .withBean("openai", InferenceProvider.class, () -> own)
        .run(it -> assertThat(it).getFailure().hasMessageContaining("a bean called openai"));
  }

  @Test
  void one_whose_module_is_missing_is_left_out(CapturedOutput output) {
    app.withClassLoader(new FilteredClassLoader(AnthropicProvider.class))
        .withPropertyValues("openai.api-key=k", "anthropic.api-key=k")
        .run(it -> assertThat(providers(it)).containsOnlyKeys("openai"));
    assertThat(output).contains("varve-anthropic is missing");
  }

  @Test
  void neither_a_key_nor_a_value_is_ever_in_the_log(CapturedOutput output) {
    app.withPropertyValues(
            "varve.providers.anthropic.api-key=sk-secret",
            "varve.providers.anthropic.properties.anthropic.effort=low")
        .run(it -> assertThat(providers(it)).hasSize(1));
    assertThat(output)
        .contains("anthropic (anthropic, the vendor's own endpoint, vendor anthropic")
        .contains("[anthropic.effort]")
        .doesNotContain("sk-secret", "low]", "=low");
    assertThat(said(Optional.empty(), Optional.of("sk-secret"), Optional.empty()).toString())
        .doesNotContain("sk-secret");
  }

  private static final String REPLY =
      """
      {"id":"x","object":"chat.completion","created":0,"model":"m","choices":[{"index":0,
       "finish_reason":"stop","message":{"role":"assistant","content":"hello"}}]}
      """;

  /** All the way to a server, to see that what was said got there. */
  @Test
  void what_was_said_is_what_is_sent_and_it_is_closed_with_the_application() throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          received.add(
              exchange.getRequestHeaders().getFirst("Authorization")
                  + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, 0);
          try (exchange) {
            exchange.getResponseBody().write(REPLY.getBytes(StandardCharsets.UTF_8));
          }
        });
    server.start();
    String url = "http://127.0.0.1:" + server.getAddress().getPort();
    var nothing = new Schema("{\"type\":\"object\",\"properties\":{},\"required\":[]}");
    var context =
        InferenceContext.of("Be brief.", "hi")
            .withTools(List.of(new ToolDescriptor("look", "Looks.", nothing)));
    var options = InferenceOptions.of("m").withAnswerSchema(nothing);
    var kept = new CopyOnWriteArrayList<InferenceProvider>();
    try {
      app.withPropertyValues(
              "openai.api-key=k1",
              "openai.base-url=" + url,
              "varve.providers.openai.wire=openai-chat",
              "varve.providers.openai.properties.openai.service_tier=flex",
              "varve.providers.lmstudio.enabled=true",
              "varve.providers.lmstudio.base-url=" + url)
          .run(it -> {
            var openai = it.getBean("openai", InferenceProvider.class);
            kept.add(openai);
            assertThat(openai.infer(context, options)).isInstanceOf(InferenceResult.Answer.class);
            it.getBean("lmstudio", InferenceProvider.class).infer(context, options);
          });
      assertThat(received).hasSize(2);
      assertThat(received.getFirst())
          .startsWith("Bearer k1")
          .contains("\"service_tier\":\"flex\"", "\"response_format\"");
      assertThat(received.getLast())
          .startsWith("Bearer none")
          .doesNotContain("\"response_format\"");
      var openai = kept.getFirst();
      assertThatThrownBy(() -> openai.infer(context, options)).hasMessageContaining("closed");
      assertThat(received).as("closed, so nothing more was sent").hasSize(2);
    } finally {
      server.stop(0);
    }
  }

  private static ProviderSettings said(
      Optional<Wire> wire, Optional<String> apiKey, Optional<Boolean> enabled) {
    var none = ProviderSettings.NONE;
    return new ProviderSettings(
        wire,
        none.baseUrl(),
        apiKey,
        enabled,
        none.vendor(),
        none.region(),
        none.timeout(),
        none.shapeInInstructions(),
        none.properties());
  }

  private static ResolvedProvider lmstudio(Wire wire) {
    var settings = said(Optional.ofNullable(wire), Optional.empty(), Optional.of(true));
    return ProviderCatalogue.resolve(Map.of("lmstudio", settings), _ -> Optional.empty())
        .getFirst();
  }

  private static ResolvedProvider xai(Wire wire) {
    var settings = said(Optional.ofNullable(wire), Optional.of("k"), Optional.empty());
    return ProviderCatalogue.resolve(Map.of("xai", settings), _ -> Optional.empty()).getFirst();
  }

  @ParameterizedTest
  @CsvSource({
    "openai, false",
    "xai, false",
    "ollama, true",
    "groq, true",
    "cerebras, true",
    "mistral, true",
    "nvidia, true",
    "openrouter, true",
    "lmstudio, true"
  })
  void whose_models_have_to_be_told_the_shape_of_an_answer(String id, boolean told) {
    assertThat(Preset.of(id)).get().extracting(Preset::shapeInInstructions).isEqualTo(told);
  }

  /** It turns away tools of which only some are strict. */
  @Test
  void cerebras_is_not_asked_for_strict_tools() {
    assertThat(Preset.of("cerebras")).get().extracting(Preset::properties).isEqualTo(Map.of());
  }

  @Test
  void what_was_measured_on_one_wire_is_not_assumed_of_another() {
    assertThat(xai(null).properties()).containsExactly(Map.entry("openai.tools.strict", "true"));
    assertThat(xai(Wire.OPENAI_RESPONSES).properties()).isEmpty();
    assertThat(lmstudio(null).shapeInInstructions()).isTrue();
    assertThat(lmstudio(Wire.OPENAI_RESPONSES).shapeInInstructions()).isFalse();
  }

  @Test
  void it_waits_no_longer_than_it_was_told_to() throws Exception {
    try (var silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      app.withPropertyValues(
              "openai.api-key=k",
              "openai.base-url=http://127.0.0.1:" + silent.getLocalPort(),
              "varve.providers.openai.timeout=300ms")
          .run(it -> {
            var openai = it.getBean("openai", InferenceProvider.class);
            assertTimeoutPreemptively(
                Duration.ofSeconds(10),
                () ->
                    assertThat(
                            openai.infer(
                                InferenceContext.of("Be brief.", "hi"), InferenceOptions.of("m")))
                        .isInstanceOf(InferenceResult.Failure.class));
          });
    }
  }
}
