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
package org.jwcarman.varve.gemini;

import com.google.genai.gaos.models.interactions.DocumentContent;
import com.google.genai.gaos.models.interactions.DocumentContentMimeType;
import com.google.genai.gaos.models.interactions.ImageContent;
import com.google.genai.gaos.models.interactions.ImageContentMimeType;
import com.google.genai.gaos.models.interactions.TextContent;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.spi.Rendering;

/** What Gemini can be shown, whether by a person or by a tool. */
final class GeminiMedia {

  /** In base64. Anything larger would be turned away, again on every call. */
  private static final int LARGEST = 50_000_000;

  private static final String OFFICE = "application/vnd.openxmlformats-officedocument.";
  private static final String OPEN = "application/vnd.oasis.opendocument.";

  private static final Set<String> IMAGES = Set.of("image/png", "image/jpeg", "image/webp");

  private static final Set<String> DOCUMENTS =
      Set.of(
          "application/pdf",
          "text/csv",
          "application/msword",
          "application/vnd.ms-excel",
          "application/vnd.ms-powerpoint",
          OFFICE + "wordprocessingml.document",
          OFFICE + "spreadsheetml.sheet",
          OFFICE + "presentationml.presentation",
          OPEN + "text",
          OPEN + "spreadsheet",
          OPEN + "presentation");

  private GeminiMedia() {}

  /** Both a person and a tool may send any of these. */
  static Shown shown(Media media) {
    String type = media.mediaType();
    if (media.data().length() <= LARGEST) {
      if (IMAGES.contains(type)) {
        return new Shown.Image(
            ImageContent.builder()
                .mimeType(ImageContentMimeType.of(type))
                .data(media.data())
                .build());
      }
      if (DOCUMENTS.contains(type)) {
        return new Shown.Document(
            DocumentContent.builder()
                .mimeType(DocumentContentMimeType.of(type))
                .data(media.data())
                .build());
      }
      // Not a type it takes from a tool, but there is nothing in one except words.
      if (type.equals("text/plain")) {
        String words = new String(Base64.getDecoder().decode(media.data()), StandardCharsets.UTF_8);
        if (!words.isBlank()) {
          return new Shown.Words(words(words));
        }
      }
    }
    return new Shown.Words(words(Rendering.omitted(media)));
  }

  static TextContent words(String text) {
    return TextContent.builder().text(text).build();
  }

  /** The client has a type for what a person sends and another for what a tool does. */
  sealed interface Shown {
    record Image(ImageContent content) implements Shown {}

    record Document(DocumentContent content) implements Shown {}

    record Words(TextContent content) implements Shown {}
  }
}
