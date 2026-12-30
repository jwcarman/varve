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
package org.jwcarman.varve.gemini;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.genai.gaos.models.interactions.ArgumentsDelta;
import com.google.genai.gaos.models.interactions.Error;
import com.google.genai.gaos.models.interactions.ErrorEvent;
import com.google.genai.gaos.models.interactions.FunctionCallStep;
import com.google.genai.gaos.models.interactions.Interaction;
import com.google.genai.gaos.models.interactions.InteractionCompletedEvent;
import com.google.genai.gaos.models.interactions.InteractionCreatedEvent;
import com.google.genai.gaos.models.interactions.InteractionSSEEvent;
import com.google.genai.gaos.models.interactions.InteractionSseEventInteraction;
import com.google.genai.gaos.models.interactions.InteractionStatus;
import com.google.genai.gaos.models.interactions.Model;
import com.google.genai.gaos.models.interactions.ModelOutputStep;
import com.google.genai.gaos.models.interactions.Step;
import com.google.genai.gaos.models.interactions.StepDelta;
import com.google.genai.gaos.models.interactions.StepDeltaData;
import com.google.genai.gaos.models.interactions.StepStart;
import com.google.genai.gaos.models.interactions.TextContent;
import com.google.genai.gaos.models.interactions.TextDelta;
import com.google.genai.gaos.models.interactions.ThoughtSignatureDelta;
import com.google.genai.gaos.models.interactions.ThoughtStep;
import com.google.genai.gaos.models.interactions.ThoughtSummaryContent;
import com.google.genai.gaos.models.interactions.ThoughtSummaryDelta;
import com.google.genai.gaos.models.interactions.UnknownInteractionSSEEvent;
import com.google.genai.gaos.utils.JSON;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.function.Function;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.Usage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What came back, whether all at once or in pieces that are put back together here. */
final class Reply {

  private static final Logger LOG = LoggerFactory.getLogger(Reply.class);

  private final Map<Integer, Step> steps = new TreeMap<>();
  private final Map<Integer, StringBuilder> arguments = new TreeMap<>();
  private String model;
  private Optional<InteractionStatus> status = Optional.empty();
  private Optional<Error> error = Optional.empty();
  private Optional<com.google.genai.gaos.models.interactions.Usage> used = Optional.empty();

  Reply(String asked) {
    this.model = asked;
  }

  void hear(Interaction whole) {
    named(whole.model().map(Model::value));
    status = whole.status();
    error = whole.errors().stream().flatMap(List::stream).findFirst();
    used = whole.usage();
    whole.steps().stream().flatMap(List::stream).forEach(it -> steps.put(steps.size(), it));
  }

  void hear(InteractionSSEEvent piece, InferenceNarrator narrator) {
    switch (piece) {
      case InteractionCreatedEvent it ->
          named(it.interaction().flatMap(InteractionSseEventInteraction::model));
      case StepStart it -> {
        var step = it.step().orElseThrow();
        steps.put(it.index().orElseThrow(), step);
        tell(step, narrator);
      }
      case StepDelta it -> add(it.index().orElseThrow(), it.delta().orElseThrow(), narrator);
      case InteractionCompletedEvent it -> it.interaction().ifPresent(this::ended);
      case ErrorEvent it -> error = it.error().or(() -> Optional.of(new Error()));
      case UnknownInteractionSSEEvent it -> unread(it.asJson());
      default -> {
        // Nothing to learn from it.
      }
    }
  }

  /**
   * What Google's own client could not read. Google gives no id to what it was told not to keep,
   * and its client cannot read how that begins or ends without one. Others may be new, and Google
   * says to expect them.
   *
   * @see <a href="https://github.com/googleapis/java-genai/issues/1281">What Google knows of it</a>
   */
  private void unread(JsonNode raw) {
    var mapper = JSON.getMapper();
    try {
      var event = raw.isTextual() ? mapper.readTree(raw.textValue()) : raw;
      var interaction = event.path("interaction");
      switch (event.path("event_type").asText()) {
        case "interaction.created" ->
            named(Optional.ofNullable(interaction.path("model").textValue()));
        case "interaction.completed" ->
            Optional.ofNullable(mapper.treeToValue(interaction, Interaction.class))
                .ifPresent(this::ended);
        default -> {
          // Nothing to learn from it.
        }
      }
    } catch (JsonProcessingException e) {
      LOG.debug("left out what cannot be read", e);
    }
  }

  private void ended(Interaction end) {
    named(end.model().map(Model::value));
    status = end.status();
    used = end.usage();
  }

  private void ended(InteractionSseEventInteraction end) {
    named(end.model());
    status = end.status().map(it -> InteractionStatus.of(it.value()));
    used = end.usage();
  }

  private void named(Optional<String> answered) {
    model = answered.filter(it -> !it.isBlank()).orElse(model);
  }

  private static void tell(Step step, InferenceNarrator narrator) {
    switch (step) {
      case ModelOutputStep it -> words(it.content()).forEach(narrator::text);
      case ThoughtStep it -> words(it.summary()).forEach(narrator::thinking);
      default -> {
        // Nothing to listen to.
      }
    }
  }

  static List<String> words(Optional<? extends List<?>> content) {
    return content.stream()
        .flatMap(List::stream)
        .filter(TextContent.class::isInstance)
        .flatMap(it -> ((TextContent) it).text().stream())
        .filter(it -> !it.isEmpty())
        .toList();
  }

  private void add(int index, StepDeltaData delta, InferenceNarrator narrator) {
    switch (delta) {
      case TextDelta it when steps.get(index) instanceof ModelOutputStep step -> {
        String more = it.text().orElse("");
        steps.put(
            index,
            step.withContent(
                List.of(GeminiMedia.words(String.join("", words(step.content())) + more))));
        if (!more.isEmpty()) {
          narrator.text(more);
        }
      }
      case ThoughtSummaryDelta it when steps.get(index) instanceof ThoughtStep step -> {
        var more = words(it.content().map(List::of));
        if (!more.isEmpty()) {
          steps.put(
              index,
              step.withSummary(
                  List.<ThoughtSummaryContent>of(
                      GeminiMedia.words(
                          String.join("", words(step.summary())) + String.join("", more)))));
          more.forEach(narrator::thinking);
        }
      }
      case ThoughtSignatureDelta it when steps.get(index) instanceof ThoughtStep step ->
          it.signature().ifPresent(signature -> steps.put(index, step.withSignature(signature)));
      case ArgumentsDelta it ->
          arguments
              .computeIfAbsent(index, _ -> new StringBuilder())
              .append(it.arguments().orElse(""));
      default -> {
        // Nothing that was asked for.
      }
    }
  }

  List<Step> steps() {
    return List.copyOf(steps.values());
  }

  /** JSON, unless the model wrote something else. */
  String argumentsOf(FunctionCallStep call) {
    return steps.entrySet().stream()
        .filter(it -> it.getValue() == call)
        .flatMap(it -> Optional.ofNullable(arguments.get(it.getKey())).stream())
        .map(StringBuilder::toString)
        .filter(it -> !it.isBlank())
        .findFirst()
        .map(it -> Thoughts.object(it).map(Thoughts::json).orElse(it))
        .orElseGet(() -> Thoughts.json(call.arguments().orElse(Map.of())));
  }

  Optional<InteractionStatus> status() {
    return status;
  }

  Optional<Error> error() {
    return error;
  }

  /** Google counts what came from a cache as part of the input, but thoughts apart from words. */
  Usage usage() {
    var words = count(com.google.genai.gaos.models.interactions.Usage::totalOutputTokens);
    var thoughts = count(com.google.genai.gaos.models.interactions.Usage::totalThoughtTokens);
    return new Usage(
        model,
        count(com.google.genai.gaos.models.interactions.Usage::totalInputTokens),
        words.isEmpty() && thoughts.isEmpty()
            ? OptionalInt.empty()
            : OptionalInt.of(words.orElse(0) + thoughts.orElse(0)),
        count(com.google.genai.gaos.models.interactions.Usage::totalCachedTokens),
        OptionalInt.empty(),
        thoughts);
  }

  private OptionalInt count(
      Function<com.google.genai.gaos.models.interactions.Usage, Optional<Integer>> which) {
    return used.flatMap(which)
        .filter(it -> it >= 0)
        .map(OptionalInt::of)
        .orElseGet(OptionalInt::empty);
  }
}
