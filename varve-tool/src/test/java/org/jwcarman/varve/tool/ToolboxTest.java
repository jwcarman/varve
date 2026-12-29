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
package org.jwcarman.varve.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Usage;

@DisplayNameGeneration(ReplaceUnderscores.class)
class ToolboxTest {

  private record Fake(String name, Function<ToolCall, ToolResult> action) implements Tool {

    @Override
    public ToolDescriptor descriptor() {
      return new ToolDescriptor(name, "Does " + name + ".", new Schema("{}"));
    }

    @Override
    public ToolResult call(ToolCall call) {
      return action.apply(call);
    }
  }

  private static final Tool READ = new Fake("read", call -> ToolResult.of(call, call.arguments()));
  private static final Tool WRITE =
      new Fake("write", call -> ToolResult.failed(call, "It is read-only."));

  private final Toolbox tools = Toolbox.of(READ, WRITE);

  @Test
  void shows_the_model_every_tool_in_order() {
    assertThat(tools.descriptors()).containsExactly(READ.descriptor(), WRITE.descriptor());
    assertThat(Toolbox.of().descriptors()).isEmpty();
  }

  @Test
  void answers_every_call_with_the_tool_it_names() {
    var write = new ToolCall("1", "write", "{}");
    var read = new ToolCall("2", "read", "{\"page\":2}");
    var wanted = new ToolCalls(List.of(write, read), Usage.unreported("m"));
    var results = wanted.calls().stream().map(tools::call).toList();
    assertThat(results)
        .containsExactly(
            ToolResult.failed(write, "It is read-only."), ToolResult.of(read, "{\"page\":2}"));
    var context =
        InferenceContext.of("Help.", "What does it say?")
            .withTools(tools.descriptors())
            .with(wanted.with(results));
    assertThat(context.activeTurn().exchanges()).hasSize(1);
  }

  @Test
  void tells_the_model_when_it_made_a_name_up() {
    var call = new ToolCall("1", "erase", "{}");
    assertThat(tools.call(call))
        .isEqualTo(ToolResult.failed(call, "There is no tool called erase."));
  }

  @Test
  void does_not_hide_that_something_broke() {
    var lost = new UncheckedIOException(new ConnectException("lost"));
    var broken =
        Toolbox.of(
            new Fake(
                "pay",
                _ -> {
                  throw lost;
                }));
    var call = new ToolCall("1", "pay", "{}");
    assertThatThrownBy(() -> broken.call(call)).isSameAs(lost);
  }

  @Test
  void has_one_tool_of_each_name() {
    var another = new Fake("read", call -> ToolResult.of(call, "something else"));
    assertThatThrownBy(() -> Toolbox.of(READ, WRITE, another))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("read");
  }

  @Test
  void takes_single_tools_and_groups_together() {
    var erase = new Fake("erase", call -> ToolResult.of(call, "gone"));
    ToolSource office = () -> List.of(READ, WRITE);
    var box = Toolbox.of(erase, office);
    assertThat(box.descriptors())
        .containsExactly(erase.descriptor(), READ.descriptor(), WRITE.descriptor());
    var call = new ToolCall("1", "read", "{}");
    assertThat(box.call(call)).isEqualTo(ToolResult.of(call, "{}"));
  }

  @Test
  void has_one_tool_of_each_name_across_groups() {
    ToolSource office = () -> List.of(READ, WRITE);
    assertThatThrownBy(() -> Toolbox.of(READ, office))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("read");
  }

  @Test
  void keeps_the_tools_a_source_had_when_it_was_made() {
    List<Tool> some = new ArrayList<>(List.of(READ));
    ToolSource changing = () -> some;
    var box = Toolbox.of(List.of(changing));
    some.clear();
    var call = new ToolCall("1", "read", "{}");
    assertThat(box.descriptors()).containsExactly(READ.descriptor());
    assertThat(box.call(call)).isEqualTo(ToolResult.of(call, "{}"));
  }
}
