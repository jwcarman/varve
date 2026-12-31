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
import java.util.Optional;
import java.util.stream.Stream;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.InputContent;
import org.jwcarman.varve.Block.Text;

/**
 * An input, what the model did about it, and the result, if there is one yet.
 *
 * @param input whatever began it: somebody's words, a reading, the next job
 * @param ambient how things were when it began. See {@link #withAmbient}.
 * @param exchanges tools it called on the way, in order
 */
public record Turn(
    List<InputContent> input,
    List<Section> ambient,
    List<Exchange> exchanges,
    Optional<Result> result) {

  public Turn {
    input = List.copyOf(input);
    if (input.isEmpty()) {
      throw new IllegalArgumentException("an input is needed");
    }
    ambient = List.copyOf(ambient);
    exchanges = List.copyOf(exchanges);
    Objects.requireNonNull(result, "result");
  }

  /** One that has only begun. */
  public static Turn of(String input) {
    return of(List.of(new Text(input)));
  }

  /** One that has only begun. */
  public static Turn of(List<InputContent> input) {
    return new Turn(input, List.of(), List.of(), Optional.empty());
  }

  public Turn with(Exchange exchange) {
    return withExchanges(Stream.concat(exchanges.stream(), Stream.of(exchange)).toList());
  }

  /**
   * Highly volatile information about the environment, such as the current time, as it is now. It
   * is kept with the newest thing in the turn, and stays there as the turn goes on, so whoever
   * saves a turn between calls has to save the one the model was shown.
   *
   * <p>The model may still see what it was told before, so tell it when something is no longer so,
   * instead of only leaving it out. Once the turn is over none of it is sent.
   */
  public Turn withAmbient(List<Section> now) {
    if (exchanges.isEmpty()) {
      return new Turn(input, now, exchanges, result);
    }
    var earlier = exchanges.subList(0, exchanges.size() - 1);
    var newest = exchanges.getLast().withAmbient(now);
    return withExchanges(Stream.concat(earlier.stream(), Stream.of(newest)).toList());
  }

  private Turn withExchanges(List<Exchange> next) {
    return new Turn(input, ambient, next, result);
  }

  public Turn ended(Result how) {
    return new Turn(input, ambient, exchanges, Optional.of(how));
  }

  public sealed interface Result {

    record Answered(List<AnswerContent> content) implements Result {
      public Answered {
        content = List.copyOf(content);
        Check.requireText(content);
      }

      /** Only the answer itself. */
      public String text() {
        return Check.textOf(content);
      }
    }

    /** There was never an answer. The input is still sent, and the model is told. */
    record Failed() implements Result {}

    /**
     * The vendor would not have it, and would not again. The whole turn is left out of what is sent
     * from now on, what its tools did included.
     */
    record Refused() implements Result {}
  }
}
