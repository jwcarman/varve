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
package org.jwcarman.varve.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result.Answered;
import org.jwcarman.varve.Usage;
import org.jwcarman.varve.tool.Toolbox;
import org.jwcarman.varve.tool.annotation.AnnotatedTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * What has to be true of every vendor, asked of a real model. Only what Varve says may pass is
 * tried again, after a while, and all of it is in the output.
 */
@DisplayNameGeneration(ReplaceUnderscores.class)
abstract class LiveChecks {

  private static final Logger LOG = LoggerFactory.getLogger(LiveChecks.class);

  /** More calls than any of this needs. */
  private static final int MOST_CALLS = 8;

  private static final int MOST_TURNS = 4;

  /** The limits of a small account are for each minute, and these add up to two. */
  private static final List<Duration> WAITS =
      List.of(Duration.ofSeconds(20), Duration.ofSeconds(40), Duration.ofSeconds(60));

  private final Shop shop = new Shop();
  private final Toolbox toolbox = Toolbox.of(AnnotatedTools.of(shop));
  private InferenceProvider provider;

  abstract InferenceProvider connect();

  abstract String model();

  /** With whatever makes it think hard. */
  abstract InferenceOptions thinking(InferenceOptions options);

  /** Whether what it thought comes back, to be sent with the results of its tools. */
  boolean givesThoughtsBack() {
    return true;
  }

  /** Whether an answer is made to fit its shape, and not only told to. */
  boolean enforcesShapes() {
    return true;
  }

  /** Whether the beginning of a conversation should be in a cache by the time it is over. */
  boolean promisesToRemember() {
    return true;
  }

  @BeforeEach
  void open() {
    provider = connect();
  }

  @AfterEach
  void close() throws Exception {
    if (provider instanceof AutoCloseable open) {
      open.close();
    }
  }

  /** How a turn went. */
  private record Run(InferenceContext context, Answer answer, String heard, List<ToolCalls> asked) {

    List<ToolResult> results() {
      return context.activeTurn().exchanges().stream()
          .flatMap(it -> it.results().stream())
          .toList();
    }
  }

  private InferenceOptions options() {
    return InferenceOptions.of(model()).withMaxOutputTokens(16_000);
  }

  private InferenceResult ask(
      InferenceContext context, InferenceOptions options, List<String> heard) {
    var result = askOnce(context, options, heard);
    for (var wait : WAITS) {
      if (!(result instanceof Failure failure) || failure.kind() != Kind.TRANSIENT) {
        return result;
      }
      LOG.info("Trying again in {} seconds", wait.toSeconds());
      LockSupport.parkNanos(wait.toNanos());
      heard.clear();
      result = askOnce(context, options, heard);
    }
    return result;
  }

  private InferenceResult askOnce(
      InferenceContext context, InferenceOptions options, List<String> heard) {
    var result = provider.infer(context, options, heard::add);
    LOG.info("{} {}: {}", provider.vendor(), model(), result);
    return result;
  }

  private Run run(String input, InferenceOptions options) {
    return run(toolbox, input, options);
  }

  private Run run(Toolbox toolbox, String input, InferenceOptions options) {
    var context =
        InferenceContext.of("You take care of the orders of a furniture shop.", input)
            .withTools(toolbox.descriptors());
    List<ToolCalls> asked = new ArrayList<>();
    for (int call = 0; call < MOST_CALLS; call++) {
      List<String> heard = new ArrayList<>();
      switch (ask(context, options, heard)) {
        case Answer answer -> {
          return new Run(context, answer, String.join("", heard), asked);
        }
        case ToolCalls calls -> {
          asked.add(calls);
          context = context.with(calls.with(calls.calls().stream().map(toolbox::call).toList()));
        }
        case InferenceResult other -> fail("neither an answer nor a call: " + other);
      }
    }
    return fail("it never answered");
  }

  @Test
  void calls_a_tool_and_then_answers_in_the_shape() {
    var shape =
        new Schema(
            """
            {"type":"object",
             "properties":{"product":{"type":"string"},"count":{"type":"integer"}},
             "required":["product","count"],
             "additionalProperties":false}
            """);

    var run = run("What was ordered in order 12, and how many?", options().withAnswerSchema(shape));

    assertThat(shop.lookedUp).containsOnly(12);
    var answer = JsonMapper.shared().readTree(run.answer().text());
    if (enforcesShapes()) {
      assertThat(answer.propertyNames()).containsExactlyInAnyOrder("product", "count");
    }
    assertThat(answer.get("product").asString()).containsIgnoringCase("chair");
    assertThat(answer.get("count").asInt()).isEqualTo(37);
    assertThat(run.heard()).isEqualTo(run.answer().text());
  }

  @Test
  void goes_on_thinking_after_a_tool() {
    var run =
        run(
            "The order I mean has the smallest prime number above 200 whose digits add up to 13."
                + " Work out which one that is, read only that order, and tell me what all of it"
                + " costs together, as digits without separators.",
            thinking(options()));

    assertThat(shop.lookedUp).containsOnly(229);
    assertThat(run.answer().text().replace(",", "")).contains("44400");
    if (givesThoughtsBack()) {
      assertThat(run.asked().getFirst().content()).hasAtLeastOneElementOfType(VendorData.class);
    }
  }

  @Test
  void fills_in_the_arguments_of_methods() {
    var run =
        run(
            "Order 3 large chairs and 1 small table, to be at 12 Mill Lane in Ashford on March 5,"
                + " 2027. Then label the new order with the name floor and the value two, and the"
                + " name color and the value red.",
            options());

    assertThat(run.results()).noneMatch(ToolResult::failed);
    assertThat(shop.placed)
        .containsExactly(
            new Shop.Order(
                List.of(
                    new Shop.Item("chair", 3, Shop.Size.LARGE),
                    new Shop.Item("table", 1, Shop.Size.SMALL)),
                new Shop.Address("12 Mill Lane", "Ashford", Optional.empty()),
                LocalDate.of(2027, 3, 5)));
    // Nothing to say may be said with a blank one, but not with a word such as "None".
    assertThat(shop.notes).hasSize(1).allMatch(it -> it == null || it.isBlank());
    assertThat(shop.labelled)
        .containsExactly(new Shop.Labelled(Shop.NEW_ORDER, Map.of("floor", "two", "color", "red")));
  }

  /** With tools of its own, so that a vendor that turns limits away fails nothing but this. */
  @Test
  void keeps_to_the_limits_of_a_tool() {
    var showroom = new Showroom();

    var run =
        run(
            Toolbox.of(AnnotatedTools.of(showroom)),
            "Book a visit to the showroom for customer KD4821, who comes with three others, so four"
                + " people in all. They want to see chairs and lamps, and to spend at most 2500."
                + " They have one wish, with the name drink and the value tea.",
            options());

    assertThat(run.results()).noneMatch(ToolResult::failed);
    assertThat(showroom.booked)
        .singleElement()
        .satisfies(visit -> {
          assertThat(visit.visitor()).isEqualTo(new Showroom.Visitor("KD4821", 4));
          // Some take the pattern of @NotBlank for all of the text, and say only a letter.
          assertThat(visit.topics())
              .hasSize(2)
              .allMatch(it -> it.startsWith("chair") || it.startsWith("lamp"));
          assertThat(visit.budget()).isEqualByComparingTo("2500");
          assertThat(visit.wishes()).containsExactly(Map.entry("drink", "tea"));
        });
  }

  /** No vendor promises that it will remember, so a conversation gets a few turns to show it. */
  @Test
  void remembers_the_beginning_of_a_conversation() {
    // Never the same twice, or an earlier run would have been remembered.
    var catalogue =
        IntStream.rangeClosed(1, 600)
            .mapToObj(it -> "Shelf " + it + " holds " + (it * 7 % 90 + 10) + " wooden chairs.")
            .collect(Collectors.joining("\n", "Catalogue " + UUID.randomUUID() + "\n", ""));
    List<Turn> history = new ArrayList<>();
    List<Usage> usages = new ArrayList<>();

    for (int shelf = 1; shelf <= MOST_TURNS && !remembered(usages); shelf++) {
      var context =
          InferenceContext.of(
                  "Answer only with the number.\n" + catalogue,
                  "What does shelf " + shelf + " hold?")
              .withHistory(history);
      if (!(ask(context, options(), new ArrayList<>()) instanceof Answer answer)) {
        fail("no answer to turn " + shelf);
        return;
      }
      usages.add(answer.usage());
      history.add(context.activeTurn().ended(new Answered(answer.content())));
    }

    assertThat(usages)
        .allSatisfy(usage -> {
          assertThat(usage.model()).isNotBlank();
          assertThat(usage.input().orElse(0)).isGreaterThan(4096);
          assertThat(usage.output().orElse(0)).isPositive();
          assertThat(usage.cacheRead().orElse(0)).isBetween(0, usage.input().orElseThrow());
        });
    if (promisesToRemember()) {
      assertThat(remembered(usages)).as("read from a cache, by turn: %s", usages).isTrue();
    }
  }

  /** More than the first time, when some already have a little that is the same for everybody. */
  private static boolean remembered(List<Usage> usages) {
    return usages.stream()
        .mapToInt(it -> it.cacheRead().orElse(0))
        .anyMatch(it -> it > usages.getFirst().cacheRead().orElse(0));
  }

  /** Only if somebody asked for it, since it costs money, and only with one of these. */
  static boolean asked(String... variables) {
    return Boolean.getBoolean("live")
        && Stream.of(variables)
            .map(System::getenv)
            .anyMatch(value -> value != null && !value.isBlank());
  }

  static String model(String vendor, String usual) {
    return System.getProperty("live." + vendor + ".model", usual);
  }
}
