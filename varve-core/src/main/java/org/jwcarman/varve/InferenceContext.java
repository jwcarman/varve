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

/**
 * Everything the model gets to know, in strata. What changes least comes first.
 *
 * <p>Vendors charge much less for the beginning of a request if they have seen the same beginning
 * before, so each provider keeps to this order. It also keeps apart what was said, what is known,
 * and what merely happens to be so.
 *
 * @param instructions what it is for, and how to behave
 * @param tools what it may ask for
 * @param summaries stand in for turns too old to include
 * @param history turns that are over, oldest first
 * @param state how things stand, whatever the input is
 * @param memory what was recalled because it bears on the input
 * @param activeTurn the turn that needs a result. It comes last because it is all that grows: from
 *     one call of a turn to the next, whatever is before it should stay as it was, or a model may
 *     lose what it was thinking.
 */
public record InferenceContext(
    String instructions,
    List<ToolDescriptor> tools,
    List<Section> summaries,
    List<Turn> history,
    List<Section> state,
    List<Section> memory,
    Turn activeTurn) {

  public InferenceContext {
    Check.required(instructions, "instructions");
    tools = List.copyOf(tools);
    summaries = List.copyOf(summaries);
    history = List.copyOf(history);
    state = List.copyOf(state);
    memory = List.copyOf(memory);
    Objects.requireNonNull(activeTurn, "activeTurn");
    if (tools.stream().map(ToolDescriptor::name).distinct().count() < tools.size()) {
      throw new IllegalArgumentException("two tools have the same name");
    }
    if (history.stream().anyMatch(turn -> turn.result().isEmpty())) {
      throw new IllegalArgumentException("a turn in the history is not over");
    }
    if (activeTurn.result().isPresent()) {
      throw new IllegalArgumentException("the active turn is already over");
    }
  }

  /** The least a model can be given. */
  public static InferenceContext of(String instructions, String input) {
    return new InferenceContext(
        instructions, List.of(), List.of(), List.of(), List.of(), List.of(), Turn.of(input));
  }

  /** The active turn has got further. */
  public InferenceContext with(Exchange exchange) {
    return withActiveTurn(activeTurn.with(exchange));
  }

  public InferenceContext withTools(List<ToolDescriptor> next) {
    return new InferenceContext(instructions, next, summaries, history, state, memory, activeTurn);
  }

  public InferenceContext withSummaries(List<Section> next) {
    return new InferenceContext(instructions, tools, next, history, state, memory, activeTurn);
  }

  public InferenceContext withHistory(List<Turn> next) {
    return new InferenceContext(instructions, tools, summaries, next, state, memory, activeTurn);
  }

  public InferenceContext withState(List<Section> next) {
    return new InferenceContext(instructions, tools, summaries, history, next, memory, activeTurn);
  }

  public InferenceContext withMemory(List<Section> next) {
    return new InferenceContext(instructions, tools, summaries, history, state, next, activeTurn);
  }

  public InferenceContext withActiveTurn(Turn next) {
    return new InferenceContext(instructions, tools, summaries, history, state, memory, next);
  }

  /** See {@link Turn#withAmbient}. */
  public InferenceContext withAmbient(List<Section> ambient) {
    return withActiveTurn(activeTurn.withAmbient(ambient));
  }
}
