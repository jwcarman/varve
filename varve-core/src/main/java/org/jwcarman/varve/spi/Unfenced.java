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

import java.util.regex.Pattern;
import org.jwcarman.varve.InferenceNarrator;

/**
 * Passes JSON on without the code block that some models put around it. It says the same however
 * the text is cut into pieces, and holds back no more than what may be part of a fence.
 */
final class Unfenced implements InferenceNarrator {

  /** What may still become the first fence. Its last word may not be whole yet. */
  private static final Pattern UNDECIDED = Pattern.compile("\\s*+(?:`{0,2}+|```[A-Za-z]*+\\s*+)");

  private static final Pattern FENCE = Pattern.compile("\\s*+```[A-Za-z]*+\\s*+");

  private enum Place {
    START,
    FENCED,
    BARE
  }

  private final InferenceNarrator narrator;
  private Place place = Place.START;
  private String held = "";

  Unfenced(InferenceNarrator narrator) {
    this.narrator = narrator;
  }

  @Override
  public void thinking(String piece) {
    narrator.thinking(piece);
  }

  @Override
  public void text(String piece) {
    String text = held + piece;
    held = "";
    if (place == Place.START) {
      if (UNDECIDED.matcher(text).matches()) {
        held = text;
        return;
      }
      var fence = FENCE.matcher(text);
      place = fence.lookingAt() ? Place.FENCED : Place.BARE;
      text = place == Place.FENCED ? text.substring(fence.end()) : text;
    }
    if (place == Place.FENCED) {
      // It is the last fence only if nothing comes after it, since JSON may have one inside.
      int end = beforeFence(text);
      held = text.substring(end);
      text = text.substring(0, end);
    }
    if (!text.isEmpty()) {
      narrator.text(text);
    }
  }

  private static int beforeFence(String text) {
    int end = beforeSpace(text, text.length());
    while (end > 0 && text.charAt(end - 1) == '`') {
      end--;
    }
    return beforeSpace(text, end);
  }

  private static int beforeSpace(String text, int from) {
    int end = from;
    while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) {
      end--;
    }
    return end;
  }
}
