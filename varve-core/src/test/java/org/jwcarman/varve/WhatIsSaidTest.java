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
package org.jwcarman.varve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.InputContent;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Failure.Kind;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Turn.Result.Answered;

/** Results, and the pieces they and what is asked are made of. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class WhatIsSaidTest {

  private static final Usage USAGE = Usage.unreported("m");
  private static final Schema NOTHING = new Schema("{}");

  @Test
  void the_text_of_an_answer_leaves_out_the_commentary() {
    List<AnswerContent> content =
        List.of(new Text("Ten "), new Commentary("Counting."), new Text("chairs."));
    assertThat(new Answer(content, USAGE).text()).isEqualTo("Ten chairs.");
    assertThat(new Truncated(content, USAGE).text()).isEqualTo("Ten chairs.");
    assertThat(new Answered(content).text()).isEqualTo("Ten chairs.");
  }

  @Test
  void the_text_of_a_tools_result_leaves_out_the_pictures() {
    var call = new ToolCall("1", "read", "{}");
    var picture = Media.of("image/png", new byte[] {1});
    var result = ToolResult.of(call, List.of(new Text("Ten "), picture, new Text("chairs.")));
    assertThat(result.text()).isEqualTo("Ten chairs.");
    assertThat(ToolResult.of(call, List.of(picture)).text()).isEmpty();
    assertThat(ToolResult.failed(call, "Gone.").text()).isEqualTo("Gone.");
  }

  @Test
  void what_was_ambient_can_be_put_with_any_exchange() {
    var call = new ToolCall("1", "read", "{}");
    var noon = List.of(new Section("clock", "Noon."));
    var one = List.of(new Section("clock", "One."));
    var exchange = new Exchange(List.of(call), List.of(ToolResult.of(call, "10")), noon);
    assertThat(exchange.withAmbient(one))
        .isEqualTo(new Exchange(exchange.request(), exchange.results(), one));
  }

  @Test
  void an_answer_says_something() {
    List<AnswerContent> content = List.of(new Commentary("Counting."));
    assertThatThrownBy(() -> new Answer(content, USAGE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Truncated(content, USAGE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void whoever_asks_for_tools_calls_one() {
    var call = new ToolCall("1", "read", "{}");
    List<ToolCallContent> asking = List.of(new Commentary("Looking."), call);
    assertThat(new ToolCalls(asking, USAGE).calls()).containsExactly(call);
    List<ToolCallContent> talking = List.of(new Commentary("Looking."));
    assertThatThrownBy(() -> new ToolCalls(talking, USAGE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("it called nothing");
  }

  @Test
  void a_result_always_says_what_was_used() {
    List<AnswerContent> content = List.of(new Text("Ten."));
    assertThatThrownBy(() -> new Answer(content, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Refusal("No.", null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Failure(Kind.UNKNOWN, "Gone.", null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void a_turn_begins_with_something() {
    List<InputContent> nothing = List.of();
    assertThatThrownBy(() -> Turn.of(nothing))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("an input is needed");
  }

  @Test
  void text_is_never_empty() {
    assertThatThrownBy(() -> new Text("")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Text(null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Schema(null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void a_picture_has_a_type_and_something_in_it() {
    var name = Optional.<String>empty();
    assertThatThrownBy(() -> new Media("picture", "AQ==", name))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("not a media type: picture");
    assertThatThrownBy(() -> new Media("image/png", "", name))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("there is nothing in it");
  }

  @Test
  void a_picture_is_not_written_out_in_a_log() {
    var picture = Media.of("image/png", new byte[] {1});
    assertThat(picture).hasToString("Media[image/png, 4 characters]");
    assertThat(picture.named("chair.png")).hasToString("Media[image/png chair.png, 4 characters]");
  }

  @Test
  void a_tool_may_say_what_it_gives_back() {
    var tool = new ToolDescriptor("read", "Reads.", NOTHING);
    assertThat(tool.output()).isEmpty();
    assertThat(tool.withOutput(NOTHING))
        .isEqualTo(new ToolDescriptor("read", "Reads.", NOTHING, Optional.of(NOTHING)));
  }

  @Test
  void a_context_takes_in_what_came_of_its_tools() {
    var call = new ToolCall("1", "read", "{}");
    var exchange = new ToolCalls(List.of(call), USAGE).with(List.of(ToolResult.of(call, "10")));
    var tools = List.of(new ToolDescriptor("read", "Reads.", NOTHING));
    var summaries = List.of(new Section("week", "Busy."));
    var context =
        InferenceContext.of("Help.", "How many?")
            .withTools(tools)
            .withSummaries(summaries)
            .with(exchange);
    assertThat(context.activeTurn().exchanges()).containsExactly(exchange);
    assertThat(context.tools()).isEqualTo(tools);
    assertThat(context.summaries()).isEqualTo(summaries);
  }

  @Test
  void whoever_listens_need_not_hear_the_thinking() {
    var heard = new StringBuilder();
    InferenceNarrator narrator = heard::append;
    narrator.thinking("Hmm.");
    narrator.text("Ten.");
    assertThat(heard).hasToString("Ten.");
  }
}
