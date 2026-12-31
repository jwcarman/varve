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
package org.jwcarman.varve.anthropic;

import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.Base64PdfSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.DocumentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.PlainTextSource;
import com.anthropic.models.messages.TextBlockParam;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.spi.Rendering;

/** What Anthropic can be shown, and how. */
final class AnthropicMedia {

  /** In base64. Anything larger would be turned away, again on every call. */
  private static final int LARGEST_IMAGE = 10_000_000;

  private AnthropicMedia() {}

  /** An image, a document, or a note that it cannot be either. */
  static ContentBlockParam shown(Media media) {
    return switch (media.mediaType()) {
      case "image/jpeg", "image/png", "image/gif", "image/webp" ->
          media.data().length() > LARGEST_IMAGE ? omitted(media) : image(media);
      case "application/pdf" ->
          document(
              media,
              DocumentBlockParam.builder()
                  .source(Base64PdfSource.builder().data(media.data()).build()));
      case "text/plain" ->
          document(
              media,
              DocumentBlockParam.builder()
                  .source(PlainTextSource.builder().data(words(media)).build()));
      default -> omitted(media);
    };
  }

  private static ContentBlockParam omitted(Media media) {
    return ContentBlockParam.ofText(
        TextBlockParam.builder().text(Rendering.omitted(media)).build());
  }

  private static ContentBlockParam image(Media media) {
    return ContentBlockParam.ofImage(
        ImageBlockParam.builder()
            .source(
                Base64ImageSource.builder()
                    .data(media.data())
                    .mediaType(Base64ImageSource.MediaType.of(media.mediaType()))
                    .build())
            .build());
  }

  private static ContentBlockParam document(Media media, DocumentBlockParam.Builder document) {
    media.name().ifPresent(document::title);
    return ContentBlockParam.ofDocument(document.build());
  }

  private static String words(Media media) {
    return new String(Base64.getDecoder().decode(media.data()), StandardCharsets.UTF_8);
  }
}
