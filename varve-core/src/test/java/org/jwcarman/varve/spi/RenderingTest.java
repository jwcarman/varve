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
package org.jwcarman.varve.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolResult;

/** How what no vendor has a place for is put into words. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class RenderingTest {

  private static final Media PICTURE = Media.of("image/png", new byte[] {1});

  @Test
  void what_is_known_is_the_state_and_then_the_memory() {
    var context =
        InferenceContext.of("Help.", "How many?")
            .withMemory(List.of(new Section("note", "Ada likes tea.")))
            .withState(List.of(new Section("stock", "Ten chairs.")));
    assertThat(Rendering.known(context))
        .isEqualTo(
            """
            <state kind="stock">
            Ten chairs.
            </state>

            <memory kind="note">
            Ada likes tea.
            </memory>\
            """);
  }

  @Test
  void nothing_known_is_nothing_said() {
    assertThat(Rendering.known(InferenceContext.of("Help.", "How many?"))).isEmpty();
  }

  @Test
  void a_shape_is_told_whole() {
    var shape = new Schema("{\"type\":\"object\"}");
    assertThat(Rendering.shape(shape))
        .contains("nothing but JSON", "no code block")
        .endsWith("\n" + shape.json());
  }

  @Test
  void only_what_was_said_aloud_is_repeated() {
    assertThat(
            Rendering.said(
                List.of(
                    new Commentary("Looking. "),
                    new VendorData("acme", "secret"),
                    new ToolCall("1", "read", "{}"),
                    new Text("Ten."))))
        .isEqualTo("Looking. Ten.");
  }

  @Test
  void what_cannot_be_shown_is_mentioned() {
    assertThat(Rendering.said(List.of(new Text("See "), PICTURE.named("chair.png"))))
        .isEqualTo("See [chair.png (image/png) cannot be shown to you]");
    assertThat(Rendering.omitted(PICTURE))
        .isEqualTo("[something (image/png) cannot be shown to you]");
  }

  @Test
  void a_tool_that_failed_says_so() {
    var call = new ToolCall("1", "read", "{}");
    assertThat(Rendering.said(ToolResult.failed(call, "gone"))).isEqualTo("Error: gone");
    assertThat(Rendering.said(ToolResult.of(call, "10"))).isEqualTo("10");
  }
}
