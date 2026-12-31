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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.varve.InferenceNarrator;

/** Some models put a code block around JSON, though they are told not to. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class UnfencedTest {

  private static String plain(String escaped) {
    return escaped.replace("~", "\n");
  }

  /** However it is cut, so that whoever listens hears just what the result says. */
  private static void comesOutAs(String expected, String text) {
    assertThat(Rendering.unfenced(text)).isEqualTo(expected);
    for (int size = 1; size <= text.length(); size++) {
      var heard = new StringBuilder();
      var narrator = Rendering.unfenced(heard::append);
      for (int from = 0; from < text.length(); from += size) {
        narrator.text(text.substring(from, Math.min(text.length(), from + size)));
      }
      assertThat(heard).as("in pieces of %d", size).hasToString(expected);
    }
  }

  /** Each ~ is the end of a line. */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '\'',
      textBlock =
          """
          ```json~{"a": 1}~```       | {"a": 1}
          ' ~```json~{"a": 1}~``` ~' | {"a": 1}
          ```~[1, 2]~```             | [1, 2]
          ```JSON {"a": 1} ```       | {"a": 1}
          ```~{~  "a": 1~}~~```~     | {~  "a": 1~}
          ```json~{"a": 1}           | {"a": 1}
          """)
  void takes_the_code_block_away(String text, String expected) {
    comesOutAs(plain(expected), plain(text));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"a\": 1}",
        " {\"a\": 1}~ ",
        "`a`",
        "``a``",
        "{\"code\": \"```java~x~```\"}",
        "Here it is:~```json~{}~```",
        "{\"a\": \"`\"} `"
      })
  void leaves_everything_else_alone(String text) {
    comesOutAs(plain(text), plain(text));
  }

  @Test
  void keeps_a_code_block_that_is_inside() {
    comesOutAs(
        "{\"code\": \"```java\nx\n``` and more\"}",
        "```json\n{\"code\": \"```java\nx\n``` and more\"}\n```");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "```", "```json~", "``"})
  void says_nothing_if_there_is_nothing_in_it(String text) {
    comesOutAs("", plain(text));
  }

  @Test
  void holds_back_only_what_may_be_a_fence_and_passes_thoughts_on() {
    List<String> heard = new ArrayList<>();
    var narrator =
        Rendering.unfenced(
            new InferenceNarrator() {
              @Override
              public void text(String piece) {
                heard.add(piece);
              }

              @Override
              public void thinking(String piece) {
                heard.add("(" + piece + ")");
              }
            });
    narrator.thinking("hmm");
    List.of("``", "`js", "on\n", "{\"a\":", " 1", "}\n", "``", "`").forEach(narrator::text);
    assertThat(heard).containsExactly("(hmm)", "{\"a\":", " 1", "}");
  }
}
