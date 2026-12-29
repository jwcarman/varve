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
import java.util.Optional;
import java.util.stream.Collectors;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.ToolResult;

/** What an MCP server sent back, as the result of a call. */
final class McpResults {

  private static final String UNKNOWN = "unknown";

  private McpResults() {}

  static ToolResult read(ToolCall call, CallToolResult result) {
    var content = result.content().stream().flatMap(item -> block(item).stream()).toList();
    if (Boolean.TRUE.equals(result.isError())) {
      return ToolResult.failed(call, reason(content));
    }
    if (content.isEmpty() && result.structuredContent() != null) {
      return ToolResult.of(call, Json.written(result.structuredContent()));
    }
    return ToolResult.of(call, content);
  }

  /** Only the words, because not every vendor takes a picture of what went wrong. */
  private static String reason(List<ToolResultContent> content) {
    var words =
        content.stream()
            .<String>mapMulti((block, found) -> {
              if (block instanceof Text(String text)) {
                found.accept(text);
              }
            })
            .collect(Collectors.joining("\n"));
    return words.isBlank() ? "The tool failed, and did not say why." : words;
  }

  private static Optional<ToolResultContent> block(Content item) {
    return switch (item) {
      case TextContent text -> text(text.text());
      case ImageContent image -> media(image.mimeType(), image.data(), Optional.empty());
      case AudioContent audio -> media(audio.mimeType(), audio.data(), Optional.empty());
      case EmbeddedResource embedded -> resource(embedded.resource());
      case ResourceLink link -> text("[resource: " + link.uri() + "]");
      default -> unreadable(UNKNOWN);
    };
  }

  private static Optional<ToolResultContent> resource(ResourceContents resource) {
    return switch (resource) {
      case TextResourceContents text -> text(text.text());
      case BlobResourceContents blob -> media(blob.mimeType(), blob.blob(), name(blob.uri()));
      default -> unreadable(UNKNOWN);
    };
  }

  private static Optional<ToolResultContent> text(String text) {
    return text.isEmpty() ? Optional.empty() : Optional.of(new Text(text));
  }

  /** The tool has run, so what cannot be shown is mentioned rather than thrown over. */
  private static Optional<ToolResultContent> media(
      String mediaType, String data, Optional<String> name) {
    if (mediaType == null) {
      return unreadable(UNKNOWN);
    }
    try {
      return Optional.of(new Media(mediaType, data, name));
    } catch (IllegalArgumentException _) {
      return unreadable(mediaType);
    }
  }

  private static Optional<ToolResultContent> unreadable(String type) {
    return text("[" + type + " content that cannot be shown]");
  }

  private static Optional<String> name(String uri) {
    return Optional.of(uri.substring(uri.lastIndexOf('/') + 1)).filter(it -> !it.isBlank());
  }
}
