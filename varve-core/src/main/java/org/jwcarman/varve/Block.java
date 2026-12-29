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

import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One piece of what is said, in either direction.
 *
 * <p>Pieces are always kept in the order they came, because some vendors insist on it. Which pieces
 * may go where is for the compiler to say.
 */
public sealed interface Block {

  /** May begin a turn. */
  sealed interface InputContent extends Block {}

  /** May come back from a tool. */
  sealed interface ToolResultContent extends Block {}

  /** May be part of the model asking for tools. */
  sealed interface ToolCallContent extends Block {}

  /** May be part of an answer. */
  sealed interface AnswerContent extends Block {}

  record Text(String text) implements InputContent, ToolResultContent, AnswerContent {
    public Text {
      requireSomething(text);
    }
  }

  /** What the model says about what it is doing, which is not its answer. */
  record Commentary(String text) implements ToolCallContent, AnswerContent {
    public Commentary {
      requireSomething(text);
    }
  }

  /**
   * The model wants this done.
   *
   * @param id says which call a result is for
   * @param arguments JSON. Nothing has checked it against the tool's schema.
   */
  record ToolCall(String id, String tool, String arguments) implements ToolCallContent {
    public ToolCall {
      Check.required(id, "a call's id");
      Check.required(tool, "a tool's name");
      Objects.requireNonNull(arguments, "arguments");
    }
  }

  /**
   * Something a vendor wants back exactly as it was, such as its model's private reasoning. Only
   * that vendor's module can read it. All others leave it out.
   */
  record VendorData(String vendor, String payload) implements ToolCallContent, AnswerContent {

    public VendorData {
      Check.required(vendor, "a vendor");
      Objects.requireNonNull(payload, "payload");
    }

    @Override
    public String toString() {
      return "VendorData[" + vendor + ", " + payload.length() + " characters]";
    }
  }

  /**
   * A picture or a document.
   *
   * @param mediaType {@code image/png}
   * @param data base64
   * @param name what somebody calls it, if anything
   */
  record Media(String mediaType, String data, Optional<String> name)
      implements InputContent, ToolResultContent {

    private static final Pattern MEDIA_TYPE = Pattern.compile("[a-z]+/[a-z0-9][a-z0-9.+-]*");

    public Media {
      if (!MEDIA_TYPE.matcher(mediaType).matches()) {
        throw new IllegalArgumentException("not a media type: " + mediaType);
      }
      if (Base64.getDecoder().decode(data).length == 0) {
        throw new IllegalArgumentException("there is nothing in it");
      }
      Objects.requireNonNull(name, "name");
    }

    public static Media of(String mediaType, byte[] bytes) {
      return new Media(mediaType, Base64.getEncoder().encodeToString(bytes), Optional.empty());
    }

    public Media named(String name) {
      return new Media(mediaType, data, Optional.of(name));
    }

    @Override
    public String toString() {
      return "Media["
          + mediaType
          + name.map(it -> " " + it).orElse("")
          + ", "
          + data.length()
          + " characters]";
    }
  }

  private static void requireSomething(String text) {
    if (text == null || text.isEmpty()) {
      throw new IllegalArgumentException("text is needed");
    }
  }
}
