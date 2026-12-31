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
package org.jwcarman.varve.jackson;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.Exchange;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result.Answered;
import org.jwcarman.varve.Turn.Result.Failed;
import org.jwcarman.varve.Turn.Result.Refused;
import org.jwcarman.varve.Usage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** Against files that must never change, or nobody could read what they saved. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class VarveJacksonModuleTest {

  private static final ToolCall FIRST = new ToolCall("c1", "readOrder", "{\"orderNumber\":12}");
  private static final ToolCall SECOND = new ToolCall("c2", "readOrder", "{}");
  private static final Media PICTURE = Media.of("image/png", new byte[] {1});

  private static final Turn TURN =
      Turn.of(List.of(new Text("How many?"), PICTURE.named("a.png"), PICTURE))
          .withAmbient(List.of(new Section("clock", "Noon.")))
          .with(
              new Exchange(
                  List.of(
                      new VendorData("anthropic", "secret"),
                      new Commentary("Looking."),
                      FIRST,
                      SECOND),
                  List.of(ToolResult.of(FIRST, "37 chairs"), new ToolResult("c2", List.of(), true)),
                  List.of()))
          .ended(new Answered(List.of(new Text("37."))));

  private static final List<Turn> TURNS =
      List.of(Turn.of("Hi"), Turn.of("Hi").ended(new Failed()), Turn.of("Hi").ended(new Refused()));

  private static final Usage USAGE =
      new Usage(
          "m",
          OptionalInt.of(7),
          OptionalInt.of(3),
          OptionalInt.of(0),
          OptionalInt.empty(),
          OptionalInt.empty());

  private static final List<InferenceResult> RESULTS =
      List.of(
          new Answer(List.of(new Text("37.")), USAGE),
          new ToolCalls(List.of(new ToolCall("c1", "t", "{}")), USAGE),
          new Truncated(List.of(new Text("3")), USAGE),
          new Refusal("No.", USAGE),
          new Failure(Failure.Kind.UNKNOWN, "It hung up.", USAGE));

  /** However an application likes its own JSON, what is saved is the same. */
  static Stream<JsonMapper> mappers() {
    return Stream.of(
        JsonMapper.builder().addModule(new VarveJacksonModule()).build(),
        JsonMapper.builder().findAndAddModules().build(),
        JsonMapper.builder()
            .addModule(new VarveJacksonModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .changeDefaultPropertyInclusion(
                it -> it.withValueInclusion(JsonInclude.Include.NON_EMPTY))
            .build());
  }

  @ParameterizedTest
  @MethodSource("mappers")
  void saves_a_turn_and_reads_it_back(JsonMapper mapper) {
    assertThat(mapper.readTree(mapper.writeValueAsString(TURN)))
        .isEqualTo(mapper.readTree(saved("turn")));
    assertThat(mapper.readValue(saved("turn"), Turn.class)).isEqualTo(TURN);
  }

  @ParameterizedTest
  @MethodSource("mappers")
  void saves_turns_however_they_ended(JsonMapper mapper) {
    var type = new TypeReference<List<Turn>>() {};

    assertThat(mapper.readTree(mapper.writerFor(type).writeValueAsString(TURNS)))
        .isEqualTo(mapper.readTree(saved("turns")));
    assertThat(mapper.readValue(saved("turns"), type)).isEqualTo(TURNS);
  }

  @ParameterizedTest
  @MethodSource("mappers")
  void saves_whatever_a_model_said(JsonMapper mapper) {
    var type = new TypeReference<List<InferenceResult>>() {};

    assertThat(mapper.readTree(mapper.writerFor(type).writeValueAsString(RESULTS)))
        .isEqualTo(mapper.readTree(saved("results")));
    assertThat(mapper.readValue(saved("results"), type)).isEqualTo(RESULTS);
  }

  @ParameterizedTest
  @MethodSource("mappers")
  void saves_a_piece_by_itself(JsonMapper mapper) {
    assertThat(mapper.readValue(mapper.writeValueAsString(FIRST), Block.class)).isEqualTo(FIRST);
  }

  /** Nothing but having it is needed. */
  @Test
  void is_found_by_spring_boot() {
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
        .withPropertyValues(
            "spring.jackson.property-naming-strategy=SNAKE_CASE",
            "spring.jackson.default-property-inclusion=non_empty")
        .run(context -> {
          var mapper = context.getBean(JsonMapper.class);

          assertThat(mapper.readTree(mapper.writeValueAsString(TURN)))
              .isEqualTo(mapper.readTree(saved("turn")));
          assertThat(mapper.readValue(saved("turn"), Turn.class)).isEqualTo(TURN);
        });
  }

  private static String saved(String name) {
    try (var file = VarveJacksonModuleTest.class.getResourceAsStream("/saved/" + name + ".json")) {
      return new String(file.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
