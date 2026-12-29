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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

@DisplayNameGeneration(ReplaceUnderscores.class)
class ToolSourceTest {

  private record Fake(String name) implements Tool {

    @Override
    public ToolDescriptor descriptor() {
      return new ToolDescriptor(name, "Does " + name + ".", new Schema("{}"));
    }

    @Override
    public ToolResult call(ToolCall call) {
      return ToolResult.of(call, name);
    }
  }

  private static final Tool GET = new Fake("get_issue");
  private static final Tool FIND = new Fake("find_issues");
  private static final Tool ERASE = new Fake("erase_issue");

  private final ToolSource issues = () -> List.of(GET, FIND, ERASE);

  @Nested
  class Only_some_names {

    @Test
    void keeps_those_in_the_order_of_the_source() {
      assertThat(issues.only("find_issues", "get_issue").tools()).containsExactly(GET, FIND);
    }

    @Test
    void does_not_mind_a_name_given_twice() {
      assertThat(issues.only("get_issue", "get_issue").tools()).containsExactly(GET);
    }

    @Test
    void says_which_ones_there_are_not() {
      var some = issues.only("get_isue", "find_issues", "close_issue");
      assertThatThrownBy(some::tools)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("no tool is called get_isue, close_issue");
    }

    @Test
    void does_not_change_when_the_array_does() {
      var names = new String[] {"get_issue"};
      var some = issues.only(names);
      names[0] = "erase_issue";
      assertThat(some.tools()).containsExactly(GET);
    }

    @Test
    void leaves_two_of_one_name_to_the_toolbox() {
      ToolSource twice = () -> List.of(GET, new Fake("get_issue"));
      var some = twice.only("get_issue");
      assertThatThrownBy(() -> Toolbox.of(some)).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  class Filtered {

    @Test
    void keeps_what_it_is_told_to() {
      assertThat(issues.filtered(tool -> tool.name().endsWith("_issue")).tools())
          .containsExactly(GET, ERASE);
      assertThat(issues.filtered(tool -> tool.description().contains("find")).tools())
          .containsExactly(FIND);
    }

    @Test
    void may_keep_nothing() {
      assertThat(issues.filtered(_ -> false).tools()).isEmpty();
    }

    @Test
    void goes_together_with_names() {
      assertThat(
              issues.filtered(tool -> !tool.name().startsWith("erase")).only("get_issue").tools())
          .containsExactly(GET);
    }
  }

  @Test
  void what_was_left_out_cannot_be_called() {
    var tools = Toolbox.of(issues.only("get_issue"));
    var call = new ToolCall("1", "erase_issue", "{}");
    assertThat(tools.call(call))
        .isEqualTo(ToolResult.failed(call, "There is no tool called erase_issue."));
  }

  @Test
  void asks_the_source_every_time() {
    var tools = new ArrayList<>(List.of(GET));
    ToolSource changing = () -> List.copyOf(tools);
    var some = changing.only("find_issues");
    var kept = changing.filtered(tool -> tool.name().startsWith("find"));
    assertThat(kept.tools()).isEmpty();
    tools.add(FIND);
    assertThat(some.tools()).containsExactly(FIND);
    assertThat(kept.tools()).containsExactly(FIND);
  }

  @Test
  void a_single_tool_is_a_source_too() {
    assertThat(GET.only("get_issue").tools()).containsExactly(GET);
  }
}
