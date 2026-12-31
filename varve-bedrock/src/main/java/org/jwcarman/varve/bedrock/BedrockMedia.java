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
package org.jwcarman.varve.bedrock;

import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.spi.Rendering;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentFormat;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentSource;
import software.amazon.awssdk.services.bedrockruntime.model.ImageBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ImageFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ImageSource;

/**
 * What Bedrock can be shown, and how. One for each request, since no two documents in it may have
 * the same name.
 */
final class BedrockMedia {

  /** In base64, for 3.75 MB and 4.5 MB. Anything larger would be turned away on every call. */
  private static final int LARGEST_IMAGE = 5_000_000;

  private static final int LARGEST_DOCUMENT = 6_000_000;

  /** Bedrock allows 200, and a number may have to be added. */
  private static final int LONGEST_NAME = 180;

  private static final Map<String, ImageFormat> IMAGES =
      Map.of(
          "image/png", ImageFormat.PNG,
          "image/jpeg", ImageFormat.JPEG,
          "image/gif", ImageFormat.GIF,
          "image/webp", ImageFormat.WEBP);

  private static final Map<String, DocumentFormat> DOCUMENTS =
      Map.of(
          "application/pdf", DocumentFormat.PDF,
          "text/csv", DocumentFormat.CSV,
          "application/msword", DocumentFormat.DOC,
          "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
              DocumentFormat.DOCX,
          "application/vnd.ms-excel", DocumentFormat.XLS,
          "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", DocumentFormat.XLSX,
          "text/html", DocumentFormat.HTML,
          "text/plain", DocumentFormat.TXT,
          "text/markdown", DocumentFormat.MD);

  private final Set<String> taken = new HashSet<>();

  /** An image, a document, or a note that it cannot be either. */
  ContentBlock shown(Media media) {
    int size = media.data().length();
    var image = IMAGES.get(media.mediaType());
    if (image != null && size <= LARGEST_IMAGE) {
      return ContentBlock.fromImage(
          ImageBlock.builder().format(image).source(ImageSource.fromBytes(bytes(media))).build());
    }
    var document = DOCUMENTS.get(media.mediaType());
    if (document != null && size <= LARGEST_DOCUMENT) {
      return ContentBlock.fromDocument(
          DocumentBlock.builder()
              .format(document)
              .name(name(media))
              .source(DocumentSource.fromBytes(bytes(media)))
              .build());
    }
    return ContentBlock.fromText(Rendering.omitted(media));
  }

  private static SdkBytes bytes(Media media) {
    return SdkBytes.fromByteArray(Base64.getDecoder().decode(media.data()));
  }

  /** In order, so that one that has a name keeps it as the conversation grows. */
  private String name(Media media) {
    String allowed =
        media
            .name()
            .map(it -> it.replaceAll("[^A-Za-z0-9 \\-()\\[\\]]", "-").replaceAll(" {2,}", " "))
            .map(it -> it.substring(0, Math.min(it.length(), LONGEST_NAME)).strip())
            .filter(it -> !it.isEmpty())
            .orElse("document");
    String name = allowed;
    for (int next = 2; !taken.add(name); next++) {
      name = allowed + "-" + next;
    }
    return name;
  }
}
