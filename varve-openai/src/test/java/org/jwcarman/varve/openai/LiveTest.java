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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;

/** Against LM Studio on this computer: {@code -Dlive.model=...}. */
@EnabledIfSystemProperty(named = "live.model", matches = ".+")
@DisplayNameGeneration(ReplaceUnderscores.class)
class LiveTest {

  @Test
  void a_real_model_reads_and_then_answers_in_the_shape() {
    var provider =
        OpenAiChatProvider.of(config ->
            config
                .apiKey("none")
                .baseUrl("http://localhost:1234/v1")
                .vendor("lmstudio")
                .stateShapes());
    var read =
        new ToolDescriptor(
            "read_order",
            "Reads what was ordered. You cannot know it without this.",
            new Schema("{\"type\":\"object\",\"properties\":{}}"));
    var context =
        InferenceContext.of("You answer questions about orders.", "How many chairs did we order?")
            .withTools(List.of(read));
    var options =
        InferenceOptions.of(System.getProperty("live.model"))
            .withAnswer(
                new Schema(
                    "{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\"}},"
                        + "\"required\":[\"count\"],\"additionalProperties\":false}"))
            .withMaxOutputTokens(2000);

    var first = (ToolCalls) provider.infer(context, options);
    System.out.println("LIVE " + first);
    var results =
        first.calls().stream().map(call -> ToolResult.of(call, "10 chairs, 1200 each")).toList();
    var pieces = new ArrayList<String>();
    var second = provider.infer(context.with(first.with(results)), options, pieces::add);
    System.out.println("LIVE " + second);

    assertThat(second)
        .isInstanceOfSatisfying(
            Answer.class,
            answer -> {
              assertThat(answer.text()).contains("10");
              assertThat(String.join("", pieces)).isEqualTo(answer.text());
            });
  }
}
