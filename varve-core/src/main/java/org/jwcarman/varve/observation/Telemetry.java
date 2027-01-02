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
import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
import io.micrometer.observation.ObservationRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What is known about one observation. Micrometer has only text, so the real values are kept here
 * for {@link VarveTracing}.
 */
final class Telemetry {

  static final String ERROR_TYPE = "error.type";

  /** When nobody said what kind of thing went wrong. */
  private static final String OTHER = "_OTHER";

  /** Something went wrong, and whoever called was told so instead of it being thrown. */
  private static final class Reported extends RuntimeException {

    private static final long serialVersionUID = 1L;

    Reported(String reason) {
      super(reason, null, false, false);
    }
  }

  private final String metric;
  private final String spanName;
  private final Map<String, Object> low = new LinkedHashMap<>();
  private final Map<String, Object> high = new LinkedHashMap<>();
  private final Map<String, Object> ifItFails = new LinkedHashMap<>();
  private long began;

  /**
   * @param metric of how long it took, which is also the name of the observation
   */
  Telemetry(String metric, String spanName) {
    this.metric = metric;
    this.spanName = spanName;
  }

  /** What Varve knows about it, if it is one of Varve's. */
  static Optional<Telemetry> of(Observation.Context context) {
    return switch (context) {
      case InferenceObservation it -> Optional.of(it.telemetry());
      case ToolObservation it -> Optional.of(it.telemetry());
      default -> Optional.empty();
    };
  }

  /** For metrics as well as traces, so it must not have many different values. */
  void low(String name, Object value) {
    low.put(name, value);
  }

  /** Only for traces. */
  void high(String name, Object value) {
    high.put(name, value);
  }

  /** What to say if it fails, and nothing else was said. */
  void ifItFails(String name, Object value) {
    ifItFails.put(name, value);
  }

  boolean hasErrorType() {
    return low.containsKey(ERROR_TYPE);
  }

  String metric() {
    return metric;
  }

  /** In nanoseconds, so far. */
  long took() {
    return System.nanoTime() - began;
  }

  /** As it really is, or the text if somebody changed it since. */
  Object typed(KeyValue told) {
    Object value = low.getOrDefault(told.getKey(), high.get(told.getKey()));
    return value != null && text(value).equals(told.getValue()) ? value : told.getValue();
  }

  /**
   * @param wrong what went wrong, if the result says that something did
   */
  <R> R observe(
      Observation.Context context,
      ObservationRegistry registry,
      Supplier<R> work,
      Function<R, Optional<String>> wrong) {
    began = System.nanoTime();
    var observation = Observation.createNotStarted(null, new Convention(), () -> context, registry);
    return observation.observe(() -> {
      var result = work.get();
      wrong.apply(result).map(Reported::new).ifPresent(observation::error);
      return result;
    });
  }

  private void failed(Throwable error) {
    low.putIfAbsent(ERROR_TYPE, error instanceof Reported ? OTHER : nameOf(error.getClass()));
    ifItFails.forEach(high::putIfAbsent);
  }

  private static String nameOf(Class<?> type) {
    return type.getCanonicalName() == null ? type.getName() : type.getCanonicalName();
  }

  private static KeyValues texts(Map<String, Object> values) {
    return KeyValues.of(
        values.entrySet().stream()
            .map(it -> KeyValue.of(it.getKey(), text(it.getValue())))
            .toList());
  }

  private static String text(Object value) {
    return value instanceof List<?> several
        ? String.join(",", several.stream().map(String::valueOf).toList())
        : String.valueOf(value);
  }

  /** An application may use a {@code GlobalObservationConvention} instead. */
  private final class Convention implements ObservationConvention<Observation.Context> {

    @Override
    public boolean supportsContext(Observation.Context context) {
      return of(context).isPresent();
    }

    @Override
    public String getName() {
      return metric;
    }

    @Override
    public String getContextualName(Observation.Context context) {
      return spanName;
    }

    @Override
    public KeyValues getLowCardinalityKeyValues(Observation.Context context) {
      Optional.ofNullable(context.getError()).ifPresent(Telemetry.this::failed);
      return texts(low);
    }

    @Override
    public KeyValues getHighCardinalityKeyValues(Observation.Context context) {
      return texts(high);
    }
  }
}
