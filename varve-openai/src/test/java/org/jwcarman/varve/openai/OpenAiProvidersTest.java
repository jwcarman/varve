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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.jwcarman.varve.openai.FakeOpenAi.respond;
import static org.jwcarman.varve.openai.OpenAiProperties.REASONING_EFFORT;
import static org.jwcarman.varve.openai.OpenAiProperties.SERVICE_TIER;
import static org.jwcarman.varve.openai.OpenAiReasoningEffort.HIGH;
import static org.jwcarman.varve.openai.OpenAiReasoningEffort.LOW;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.slf4j.LoggerFactory;

/** Several at once, each set up in its own way. */
@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class OpenAiProvidersTest {

  private static final InferenceContext CONTEXT = InferenceContext.of("Count things.", "How many?");
  private static final InferenceOptions OPTIONS = InferenceOptions.of("some-model");

  private static FakeOpenAi.Reply saying(String text) {
    String body =
        """
        {"id":"x","object":"chat.completion","created":1,"model":"m",
         "choices":[{"index":0,"finish_reason":"stop",
                     "message":{"role":"assistant","content":"%s"}}]}\
        """
            .formatted(text);
    return exchange -> respond(exchange, 200, body);
  }

  private static String text(InferenceResult result) {
    return ((Answer) result).text();
  }

  @Test
  void many_are_live_at_once_and_none_hears_of_another() throws Exception {
    try (var first = new FakeOpenAi(saying("from the first"));
        var second = new FakeOpenAi(saying("from the second"));
        var openai =
            OpenAiChatProvider.of(
                it -> it.apiKey("a").baseUrl(first.url).property(REASONING_EFFORT, HIGH));
        var other =
            OpenAiChatProvider.of(it ->
                it.apiKey("b").baseUrl(second.url).vendor("x_ai").property(REASONING_EFFORT, LOW));
        var callers = Executors.newVirtualThreadPerTaskExecutor()) {
      List<InferenceProvider> providers = List.of(openai, other);
      List<Future<String>> answers = new ArrayList<>();
      for (int i = 0; i < 100; i++) {
        var provider = providers.get(i % 2);
        answers.add(callers.submit(() -> text(provider.infer(CONTEXT, OPTIONS))));
      }
      for (int i = 0; i < 100; i++) {
        assertThat(answers.get(i).get())
            .isEqualTo(i % 2 == 0 ? "from the first" : "from the second");
      }
      assertThat(providers).extracting(InferenceProvider::vendor).containsExactly("openai", "x_ai");
      assertThat(first.received)
          .hasSize(50)
          .allMatch(it -> it.get("reasoning_effort").asText().equals("high"));
      assertThat(second.received)
          .hasSize(50)
          .allMatch(it -> it.get("reasoning_effort").asText().equals("low"));
    }
  }

  @Test
  void a_call_may_differ_from_what_is_usual_for_its_provider() throws Exception {
    try (var vendor = new FakeOpenAi(saying("Ten."))) {
      var provider =
          OpenAiChatProvider.of(it ->
              it.client(vendor.client)
                  .property(REASONING_EFFORT, HIGH)
                  .property("openai.service_tier", "flex"));
      provider.infer(CONTEXT, OPTIONS.withProperty(REASONING_EFFORT, LOW));
      provider.infer(CONTEXT, OPTIONS);
      assertThat(vendor.received)
          .extracting(
              it -> it.get("reasoning_effort").asText() + " " + it.get("service_tier").asText())
          .containsExactly("low flex", "high flex");
    }
  }

  @Test
  void nothing_is_sent_that_nobody_set() throws Exception {
    try (var vendor = new FakeOpenAi(saying("Ten."))) {
      OpenAiChatProvider.of(it -> it.client(vendor.client)).infer(CONTEXT, OPTIONS);
      assertThat(vendor.received.getFirst().properties())
          .extracting(Map.Entry::getKey)
          .containsExactlyInAnyOrder("model", "messages");
    }
  }

  @Test
  void a_setting_nobody_knows_is_mentioned_once_and_never_sent() throws Exception {
    var log = (Logger) LoggerFactory.getLogger(OpenAiSettings.class);
    var heard = new ListAppender<ILoggingEvent>();
    heard.start();
    log.addAppender(heard);
    try (var vendor = new FakeOpenAi(saying("Ten."))) {
      var provider =
          OpenAiChatProvider.of(it -> it.client(vendor.client).property("openai.seed", "42"));
      var options =
          OPTIONS
              .withProperty("openai.top_k", "3")
              .withProperty("anthropic.thinking.budget_tokens", "4096");
      provider.validate(options);
      provider.infer(CONTEXT, options);
      provider.infer(CONTEXT, options);
      assertThat(heard.list)
          .extracting(ILoggingEvent::getFormattedMessage)
          .satisfiesExactly(
              first -> assertThat(first).startsWith("openai.seed").contains("openai.service_tier"),
              second -> assertThat(second).startsWith("openai.top_k"));
      assertThat(vendor.received.toString()).doesNotContain("42", "top_k", "4096");
    } finally {
      log.detachAppender(heard);
    }
  }

  @Test
  void a_value_that_cannot_be_is_found_before_anybody_is_asked() throws Exception {
    try (var vendor = new FakeOpenAi(saying("Ten."))) {
      assertThatThrownBy(() ->
              OpenAiChatProvider.of(
                  it -> it.client(vendor.client).property("openai.reasoning.effort", "extreme")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(
              "openai.reasoning.effort must be one of NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX,"
                  + " not extreme");
      assertThatThrownBy(() ->
              OpenAiChatProvider.of(
                  it -> it.client(vendor.client).property("anthropic.effort", "high")))
          .isInstanceOf(IllegalArgumentException.class);
      var provider = OpenAiChatProvider.of(it -> it.client(vendor.client));
      var options = OPTIONS.withProperty(SERVICE_TIER.name(), "yesterday");
      assertThatThrownBy(() -> provider.validate(options))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> OPTIONS.withProperty("effort", "high"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(vendor.received).isEmpty();
    }
  }

  @Test
  void a_client_belongs_to_whoever_made_it() throws Exception {
    try (var vendor = new FakeOpenAi(saying("Ten."))) {
      OpenAiChatProvider.of(it -> it.client(vendor.client)).close();
      var still = OpenAiChatProvider.of(it -> it.client(vendor.client));
      assertThat(still.infer(CONTEXT, OPTIONS)).isInstanceOf(Answer.class);

      var own = OpenAiChatProvider.of(it -> it.apiKey("a").baseUrl(vendor.url));
      assertThat(own.infer(CONTEXT, OPTIONS)).isInstanceOf(Answer.class);
      own.close();
      assertThatThrownBy(() -> own.infer(CONTEXT, OPTIONS))
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void a_key_is_asked_for_at_once() {
    assertThatThrownBy(() -> OpenAiChatProvider.of(it -> it.baseUrl("http://localhost/v1")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void what_makes_no_sense_is_turned_away_at_once() {
    var never = Duration.ZERO;
    assertThatThrownBy(() -> OpenAiChatProvider.of(it -> it.timeout(never)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenAiChatProvider.of(it -> it.vendor(" ")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenAiChatProvider.of(it -> it.apiKey(" ")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void one_call_is_made_however_it_goes_and_no_longer_than_allowed() throws Exception {
    try (var broken = new FakeOpenAi(it -> respond(it, 500, "{}"));
        var provider = OpenAiChatProvider.of(it -> it.apiKey("a").baseUrl(broken.url))) {
      assertThat(provider.infer(CONTEXT, OPTIONS)).isInstanceOf(Failure.class);
      assertThat(broken.received).hasSize(1);
    }
    var release = new CountDownLatch(1);
    try (var stuck =
            new FakeOpenAi(_ -> {
              try {
                release.await();
              } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
              }
            });
        var provider =
            OpenAiChatProvider.of(
                it -> it.apiKey("a").baseUrl(stuck.url).timeout(Duration.ofMillis(300)))) {
      try {
        assertTimeoutPreemptively(
            Duration.ofSeconds(5),
            () ->
                assertThat(provider.infer(CONTEXT, OPTIONS))
                    .isInstanceOfSatisfying(
                        Failure.class,
                        it -> assertThat(it.kind()).isEqualTo(Failure.Kind.UNKNOWN)));
      } finally {
        release.countDown();
      }
    }
  }
}
