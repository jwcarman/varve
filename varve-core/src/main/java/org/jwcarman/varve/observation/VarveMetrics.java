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

import io.micrometer.common.KeyValue;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.MeterObservationHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import java.time.Duration;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import java.util.stream.DoubleStream;
import java.util.stream.Stream;
import org.jwcarman.varve.Usage;

/**
 * Counts tokens, and times model calls, their pieces and tool calls, with the names and buckets
 * that the conventions have for them. Micrometer's own handler would only know how long each call
 * took.
 *
 * <p>Register it ahead of Micrometer's {@code DefaultMeterObservationHandler}, in the same {@link
 * ObservationHandler.FirstMatchingCompositeObservationHandler}. The Spring Boot starter does. It
 * leaves every observation that is not Varve's to that.
 */
public final class VarveMetrics implements MeterObservationHandler<Observation.Context> {

  private static final Duration[] TIMES =
      Stream.of(10, 25, 50, 100, 250, 500, 1_000, 2_500, 5_000, 10_000, 30_000, 60_000)
          .map(Duration::ofMillis)
          .toArray(Duration[]::new);

  /** From 1 to 67,108,864, each four times the one before. */
  private static final double[] TOKENS = DoubleStream.iterate(1, it -> it * 4).limit(14).toArray();

  private static final String INFERENCE = "gen_ai.client.inference.";

  private final MeterRegistry meters;

  public VarveMetrics(MeterRegistry meters) {
    this.meters = Objects.requireNonNull(meters, "meters");
  }

  @Override
  public boolean supportsContext(Observation.Context context) {
    return Telemetry.of(context).isPresent();
  }

  @Override
  public void onStop(Observation.Context context) {
    var tags = tags(context);
    Telemetry.of(context).ifPresent(it -> time(it.metric(), tags, it.took()));
    if (context instanceof InferenceObservation inference) {
      inference.usage().ifPresent(it -> count(it, tags));
      chunks(inference, tags);
    }
  }

  private static Tags tags(Observation.Context context) {
    return Tags.of(
        context.getLowCardinalityKeyValues().stream()
            .map((KeyValue it) -> Tag.of(it.getKey(), it.getValue()))
            .toList());
  }

  private void time(String name, Tags tags, long nanos) {
    Timer.builder(name)
        .serviceLevelObjectives(TIMES)
        .tags(tags)
        .register(meters)
        .record(nanos, TimeUnit.NANOSECONDS);
  }

  private void count(Usage usage, Tags tags) {
    each("input_tokens", usage.input(), tags);
    each("output_tokens", usage.output(), tags);
    // No vendor's count is split by what the tokens were for, so the conventions ask for this.
    var split = tags.and("gen_ai.token.modality", "unknown");
    all("input_tokens", usage.input(), split);
    all("output_tokens", usage.output(), split);
    all("cache_read.input_tokens", usage.cacheRead(), split);
    all("cache_write.input_tokens", usage.cacheWrite(), split);
    all("reasoning.output_tokens", usage.reasoning(), tags);
  }

  private void each(String what, OptionalInt tokens, Tags tags) {
    tokens.ifPresent(it ->
        DistributionSummary.builder(INFERENCE + "operation." + what)
            .baseUnit("tokens")
            .serviceLevelObjectives(TOKENS)
            .tags(tags)
            .register(meters)
            .record(it));
  }

  private void all(String what, OptionalInt tokens, Tags tags) {
    tokens.stream()
        .filter(it -> it > 0)
        .forEach(it ->
            Counter.builder(INFERENCE + "usage." + what)
                .baseUnit("tokens")
                .tags(tags)
                .register(meters)
                .increment(it));
  }

  /** The conventions do not have what went wrong on these. */
  private void chunks(InferenceObservation inference, Tags tags) {
    var without =
        Tags.of(tags.stream().filter(it -> !it.getKey().equals(Telemetry.ERROR_TYPE)).toList());
    inference.toFirstChunk().ifPresent(it -> time(INFERENCE + "time_to_first_chunk", without, it));
    inference.betweenChunks().forEach(it -> time(INFERENCE + "time_per_output_chunk", without, it));
  }
}
