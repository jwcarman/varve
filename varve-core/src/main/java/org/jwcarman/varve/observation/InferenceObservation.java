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
package org.jwcarman.varve.observation;

import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.Kind;
import io.micrometer.observation.transport.SenderContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Supplier;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.Usage;

/**
 * One call to a model, as metrics and traces are told of it. For whoever writes a provider: say
 * what is known before the call, {@link #observe} it, and say the rest as it becomes known.
 *
 * <p>What a provider does not know it does not say.
 */
public final class InferenceObservation extends SenderContext<Object> {

  static final String DURATION = "gen_ai.client.inference.duration";
  private static final String FINISH_REASONS = "gen_ai.response.finish_reasons";

  private static final double NANOS = 1e9;

  private final Telemetry telemetry;
  private final List<Long> betweenChunks = new ArrayList<>();
  private Optional<Usage> usage = Optional.empty();
  private OptionalLong toFirstChunk = OptionalLong.empty();
  private long lastChunk;

  /**
   * @param vendor as the conventions name it, if they do
   */
  public InferenceObservation(String vendor, InferenceOptions options) {
    super((_, _, _) -> {}, Kind.CLIENT);
    setCarrier(new Object());
    this.telemetry = new Telemetry(DURATION, "chat " + options.model());
    telemetry.low("gen_ai.operation.name", "chat");
    telemetry.low("gen_ai.provider.name", Objects.requireNonNull(vendor, "vendor"));
    telemetry.low("gen_ai.request.model", options.model());
    telemetry.ifItFails(FINISH_REASONS, List.of("error"));
    options.maxOutputTokens().ifPresent(this::maxTokens);
    if (options.answerSchema().isPresent()) {
      telemetry.high("gen_ai.output.type", "json");
    }
  }

  /** Where the vendor is, if this is a URL that says so. */
  public InferenceObservation server(String url) {
    try {
      var uri = new URI(url);
      int port = port(uri);
      if (uri.getHost() != null && port > 0) {
        telemetry.low("server.address", uri.getHost());
        telemetry.low("server.port", (long) port);
      }
    } catch (URISyntaxException _) {
      // The call itself will say so, and better.
    }
    return this;
  }

  private static int port(URI uri) {
    if (uri.getPort() > 0) {
      return uri.getPort();
    }
    return switch (uri.getScheme()) {
      case "https" -> 443;
      case "http" -> 80;
      case null, default -> -1;
    };
  }

  /** If the vendor is told another limit than the options say. */
  public InferenceObservation maxTokens(int most) {
    telemetry.high("gen_ai.request.max_tokens", (long) most);
    return this;
  }

  /** How hard the model is asked to think, exactly as the vendor is told. */
  public InferenceObservation reasoningLevel(String level) {
    telemetry.high("gen_ai.request.reasoning.level", level);
    return this;
  }

  /** Exactly as the vendor is told. */
  public InferenceObservation requestedServiceTier(String tier) {
    telemetry.high("gen_ai.request.service_tier", tier);
    return this;
  }

  public InferenceObservation temperature(double temperature) {
    telemetry.high("gen_ai.request.temperature", temperature);
    return this;
  }

  public InferenceObservation topP(double topP) {
    telemetry.high("gen_ai.request.top_p", topP);
    return this;
  }

  /** The answer is asked for in pieces. */
  public InferenceObservation streamed() {
    telemetry.high("gen_ai.request.stream", true);
    return this;
  }

  /**
   * What the conventions have only for this vendor. It is for traces, and never for metrics.
   *
   * @param name such as {@code openai.api.type}
   */
  public InferenceObservation vendorAttribute(String name, String value) {
    telemetry.high(name, value);
    return this;
  }

  /**
   * A piece arrived that has something new in it: words, thoughts, or part of a tool call. One that
   * only begins or ends something, or only counts, is not one of these.
   */
  public void chunk() {
    long now = telemetry.took();
    if (toFirstChunk.isEmpty()) {
      toFirstChunk = OptionalLong.of(now);
      telemetry.high("gen_ai.response.time_to_first_chunk", now / NANOS);
    } else {
      betweenChunks.add(now - lastChunk);
    }
    lastChunk = now;
  }

  public void responseId(String id) {
    telemetry.high("gen_ai.response.id", id);
  }

  /** Only if the vendor said which model it was. */
  public void responseModel(String name) {
    telemetry.low("gen_ai.response.model", name);
  }

  /** As the vendor said it. */
  public void responseServiceTier(String tier) {
    telemetry.low("gen_ai.response.service_tier", tier);
  }

  /** Why it stopped, in the vendor's own word. */
  public void finishReason(String reason) {
    telemetry.high(FINISH_REASONS, List.of(reason));
  }

  /** What kind of error the vendor, or its client, said there was. It must not be a sentence. */
  public void errorType(String type) {
    telemetry.low(Telemetry.ERROR_TYPE, type);
  }

  /**
   * Makes the call, and reports it.
   *
   * @param registry where to, which may be {@link ObservationRegistry#NOOP}
   */
  public InferenceResult observe(ObservationRegistry registry, Supplier<InferenceResult> call) {
    return telemetry.observe(
        this,
        registry,
        () -> {
          var result = call.get();
          used(result.usage());
          return result;
        },
        this::wrong);
  }

  private void used(Usage given) {
    usage = Optional.of(given);
    given.input().ifPresent(it -> telemetry.high("gen_ai.usage.input_tokens", (long) it));
    given.output().ifPresent(it -> telemetry.high("gen_ai.usage.output_tokens", (long) it));
    unlessZero("gen_ai.usage.cache_read.input_tokens", given.cacheRead());
    unlessZero("gen_ai.usage.cache_write.input_tokens", given.cacheWrite());
    unlessZero("gen_ai.usage.reasoning.output_tokens", given.reasoning());
  }

  private void unlessZero(String name, OptionalInt count) {
    count.stream().filter(it -> it > 0).forEach(it -> telemetry.high(name, (long) it));
  }

  private Optional<String> wrong(InferenceResult result) {
    return switch (result) {
      case Failure it -> Optional.of(it.reason());
      // Some vendors refuse by way of an error.
      case Refusal it when telemetry.hasErrorType() -> Optional.of(it.reason());
      default -> Optional.empty();
    };
  }

  Telemetry telemetry() {
    return telemetry;
  }

  /** None, if something was thrown before there was a result. */
  Optional<Usage> usage() {
    return usage;
  }

  /** In nanoseconds, like those between the others. */
  OptionalLong toFirstChunk() {
    return toFirstChunk;
  }

  List<Long> betweenChunks() {
    return betweenChunks;
  }
}
