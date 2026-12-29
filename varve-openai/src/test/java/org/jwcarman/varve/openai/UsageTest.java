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

import static org.assertj.core.api.Assertions.assertThat;
import static org.jwcarman.varve.openai.FakeOpenAi.respond;
import static org.jwcarman.varve.openai.FakeOpenAi.stream;

import java.io.IOException;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.Usage;

@Timeout(30)
@DisplayNameGeneration(ReplaceUnderscores.class)
class UsageTest {

  private static final String ALL =
      """
      {"prompt_tokens":100,"completion_tokens":7,"total_tokens":107,\
      "prompt_tokens_details":{"cached_tokens":64,"cache_write_tokens":32},\
      "completion_tokens_details":{"reasoning_tokens":5}}\
      """;
  private static final Usage USAGE = usage(100, 7, 64, 32, 5);
  private static final InferenceNarrator NOBODY = _ -> {};

  private static Usage usage(int in, int out, int read, int written, int thought) {
    return new Usage(
        "some-model-v2",
        OptionalInt.of(in),
        OptionalInt.of(out),
        OptionalInt.of(read),
        OptionalInt.of(written),
        OptionalInt.of(thought));
  }

  private static String body(String object, String choice, String usage) {
    return """
    {"id":"x","object":"%s","created":1,"model":"some-model-v2",\
    "choices":[{"index":0,%s}],"usage":%s}\
    """
        .formatted(object, choice, usage);
  }

  private static String piece(String text) {
    return body(
        "chat.completion.chunk",
        "\"delta\":{\"content\":\"" + text + "\"},\"finish_reason\":null",
        ALL);
  }

  private static InferenceResult asked(FakeOpenAi.Reply reply, boolean narrated) throws Exception {
    try (var vendor = new FakeOpenAi(reply)) {
      var provider = OpenAiChatProvider.of(it -> it.client(vendor.client));
      var context = InferenceContext.of("Count things.", "How many?");
      var options = InferenceOptions.of("some-model");
      return narrated ? provider.infer(context, options, NOBODY) : provider.infer(context, options);
    }
  }

  private static FakeOpenAi.Reply whole(String message, String reason, String usage) {
    return it ->
        respond(
            it,
            200,
            body(
                "chat.completion",
                "\"message\":%s,\"finish_reason\":\"%s\"".formatted(message, reason),
                usage));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "Answer    | stop   | {\"role\":\"assistant\",\"content\":\"Ten.\"}",
        "Truncated | length | {\"role\":\"assistant\",\"content\":\"Te\"}",
        "Refusal   | stop   | {\"role\":\"assistant\",\"content\":null,\"refusal\":\"No.\"}",
        "Failure   | stop   | {\"role\":\"assistant\",\"content\":\"\"}",
        "ToolCalls | tool_calls | {\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":\"{}\"}}]}"
      })
  void comes_with_whatever_came_of_it(String expected, String reason, String message)
      throws Exception {
    var result = asked(whole(message, reason, ALL), false);
    assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
    assertThat(result.usage()).isEqualTo(USAGE);
  }

  @Test
  void is_not_lost_with_an_answer_that_never_ended() throws Exception {
    assertThat(asked(it -> stream(it, piece("Te")), true))
        .isInstanceOf(Failure.class)
        .extracting(InferenceResult::usage)
        .isEqualTo(USAGE);
  }

  @Test
  void is_not_lost_with_the_connection() throws Exception {
    FakeOpenAi.Reply breaking =
        it -> {
          stream(it, piece("Te"), "{\"error\":{\"message\":\"overloaded\"}}");
          throw new IOException("gone");
        };
    assertThat(asked(breaking, true))
        .isInstanceOf(Failure.class)
        .extracting(InferenceResult::usage)
        .isEqualTo(USAGE);
  }

  @Test
  void that_makes_no_sense_does_not_spoil_a_good_answer() throws Exception {
    var none = OptionalInt.empty();
    String odd = "{\"prompt_tokens\":\"many\",\"completion_tokens\":7}";
    var result = asked(whole("{\"role\":\"assistant\",\"content\":\"Ten.\"}", "stop", odd), false);
    assertThat(result).isInstanceOf(Answer.class);
    assertThat(result.usage())
        .isEqualTo(new Usage("some-model-v2", none, OptionalInt.of(7), none, none, none));
  }
}
