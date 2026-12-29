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
package org.jwcarman.varve.tool.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.spec.McpSchema.AudioContent;
import io.modelcontextprotocol.spec.McpSchema.BlobResourceContents;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.EmbeddedResource;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import io.modelcontextprotocol.spec.McpSchema.ResourceContents;
import io.modelcontextprotocol.spec.McpSchema.ResourceLink;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.ToolResult;

@DisplayNameGeneration(ReplaceUnderscores.class)
class McpResultsTest {

  private static final ToolCall CALL = new ToolCall("1", "look", "{}");
  private static final String DATA = "AAEC";

  private static List<ToolResultContent> read(Content... content) {
    var result = McpResults.read(CALL, new CallToolResult(List.of(content), false, null, null));
    assertThat(result.callId()).isEqualTo("1");
    assertThat(result.failed()).isFalse();
    return result.content();
  }

  private static ToolResult failed(Content... content) {
    return McpResults.read(CALL, new CallToolResult(List.of(content), true, null, null));
  }

  private static TextContent text(String text) {
    return TextContent.builder(text).build();
  }

  private static ImageContent image(String data, String mediaType) {
    return ImageContent.builder(data, mediaType).build();
  }

  private static EmbeddedResource embedded(ResourceContents resource) {
    return EmbeddedResource.builder(resource).build();
  }

  private static EmbeddedResource file(String uri) {
    return embedded(BlobResourceContents.builder(uri, DATA).mimeType("application/pdf").build());
  }

  @Test
  void keeps_words_and_pictures_in_order() {
    assertThat(read(text("before"), image(DATA, "image/png"), text(""), text("after")))
        .containsExactly(
            new Text("before"), new Media("image/png", DATA, Optional.empty()), new Text("after"));
  }

  @Test
  void keeps_sound() {
    assertThat(read(AudioContent.builder(DATA, "audio/wav").build()))
        .containsExactly(new Media("audio/wav", DATA, Optional.empty()));
  }

  @Test
  void keeps_what_a_resource_holds() {
    assertThat(
            read(
                embedded(TextResourceContents.builder("file:///a.txt", "words").build()),
                file("file:///docs/a.pdf"),
                file("file:///docs/")))
        .containsExactly(
            new Text("words"),
            new Media("application/pdf", DATA, Optional.of("a.pdf")),
            new Media("application/pdf", DATA, Optional.empty()));
  }

  @Test
  void says_where_a_linked_resource_is() {
    assertThat(read(ResourceLink.builder().uri("file:///a.txt").name("a").build()))
        .containsExactly(new Text("[resource: file:///a.txt]"));
  }

  @Test
  void mentions_what_it_cannot_show() {
    Content strange = Map::of;
    ResourceContents neither =
        new ResourceContents() {
          @Override
          public String uri() {
            return "file:///b";
          }

          @Override
          public String mimeType() {
            return "text/plain";
          }

          @Override
          public Map<String, Object> meta() {
            return Map.of();
          }
        };
    var untyped = embedded(BlobResourceContents.builder("file:///a", DATA).build());
    assertThat(read(image("not base64!", "image/png"), untyped, strange, embedded(neither)))
        .containsExactly(
            new Text("[image/png content that cannot be shown]"),
            new Text("[unknown content that cannot be shown]"),
            new Text("[unknown content that cannot be shown]"),
            new Text("[unknown content that cannot be shown]"));
  }

  @Test
  void falls_back_to_data_when_there_are_no_words() {
    var result = McpResults.read(CALL, new CallToolResult(List.of(), false, Map.of("n", 1), null));
    assertThat(result).isEqualTo(ToolResult.of(CALL, "{\"n\":1}"));
    var both =
        McpResults.read(
            CALL, new CallToolResult(List.of(text("one")), false, Map.of("n", 1), null));
    assertThat(both).isEqualTo(ToolResult.of(CALL, "one"));
  }

  @Test
  void may_have_nothing_to_say() {
    assertThat(read()).isEmpty();
  }

  @Test
  void says_why_it_failed_in_words_alone() {
    assertThat(failed(text("No such file."), image(DATA, "image/png"), text("Try another.")))
        .isEqualTo(ToolResult.failed(CALL, "No such file.\nTry another."));
    assertThat(failed(image(DATA, "image/png")))
        .isEqualTo(ToolResult.failed(CALL, "The tool failed, and did not say why."));
  }
}
