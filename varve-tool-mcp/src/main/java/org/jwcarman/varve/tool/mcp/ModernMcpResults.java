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

import io.modelcontextprotocol.modern.McpSchema.AudioContent;
import io.modelcontextprotocol.modern.McpSchema.BlobResourceContents;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Content;
import io.modelcontextprotocol.modern.McpSchema.EmbeddedResource;
import io.modelcontextprotocol.modern.McpSchema.ImageContent;
import io.modelcontextprotocol.modern.McpSchema.ResourceContents;
import io.modelcontextprotocol.modern.McpSchema.ResourceLink;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.TextResourceContents;
import java.util.Optional;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.ToolResult;

/**
 * {@link McpResults} for the SDK's 2026-07-28 types, which have the same names and shapes as the
 * older ones and nothing in common with them.
 */
final class ModernMcpResults {

  private ModernMcpResults() {}

  static ToolResult read(ToolCall call, CallToolResult result) {
    var content = result.content().stream().flatMap(item -> block(item).stream()).toList();
    return McpResults.result(call, content, result.isError(), result.structuredContent());
  }

  private static Optional<ToolResultContent> block(Content item) {
    return switch (item) {
      case TextContent text -> McpResults.text(text.text());
      case ImageContent image -> McpResults.media(image.mimeType(), image.data(), Optional.empty());
      case AudioContent audio -> McpResults.media(audio.mimeType(), audio.data(), Optional.empty());
      case EmbeddedResource embedded -> resource(embedded.resource());
      case ResourceLink link -> McpResults.link(link.uri());
      default -> McpResults.unreadable();
    };
  }

  private static Optional<ToolResultContent> resource(ResourceContents resource) {
    return switch (resource) {
      case TextResourceContents text -> McpResults.text(text.text());
      case BlobResourceContents blob -> McpResults.blob(blob.mimeType(), blob.blob(), blob.uri());
      default -> McpResults.unreadable();
    };
  }
}
