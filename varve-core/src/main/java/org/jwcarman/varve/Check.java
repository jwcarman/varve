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
package org.jwcarman.varve;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.Text;

/** Checks shared by everything that carries words. */
final class Check {

  private Check() {}

  static void required(String text, String what) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException(what + " is needed");
    }
  }

  static void present(Usage usage) {
    Objects.requireNonNull(usage, "usage");
  }

  static String textOf(List<? extends Block> content) {
    return content.stream()
        .<String>mapMulti((block, found) -> {
          if (block instanceof Text(String text)) {
            found.accept(text);
          }
        })
        .collect(Collectors.joining());
  }

  static void requireText(List<AnswerContent> content) {
    required(textOf(content), "an answer's text");
  }
}
