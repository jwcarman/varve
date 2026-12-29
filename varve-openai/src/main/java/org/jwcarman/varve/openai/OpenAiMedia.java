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
package org.jwcarman.varve.openai;

import org.jwcarman.varve.Block.Media;

/** What OpenAI can be shown, and how. */
final class OpenAiMedia {

  private OpenAiMedia() {}

  static boolean isImage(Media media) {
    return media.mediaType().startsWith("image/");
  }

  static boolean isDocument(Media media) {
    return media.mediaType().equals("application/pdf");
  }

  static String url(Media media) {
    return "data:" + media.mediaType() + ";base64," + media.data();
  }

  /** OpenAI will not have a file without one. */
  static String fileName(Media media) {
    return media.name().orElse("document.pdf");
  }
}
