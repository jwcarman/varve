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

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.propagation.Propagator;
import java.util.List;

/**
 * Writes the numbers, flags and lists of a model call on its span as what they are, as the
 * conventions ask. Micrometer's own handlers would write all of them as text.
 *
 * <p>Register it ahead of Micrometer's tracing handlers, in the same {@link
 * ObservationHandler.FirstMatchingCompositeObservationHandler}. The Spring Boot starter does. It
 * leaves every observation that is not a model call to them.
 */
public final class VarveTracing
    extends PropagatingSenderTracingObservationHandler<InferenceObservation> {

  public VarveTracing(Tracer tracer, Propagator propagator) {
    super(tracer, propagator);
  }

  @Override
  public boolean supportsContext(Observation.Context context) {
    return context instanceof InferenceObservation;
  }

  @Override
  public void tagSpan(InferenceObservation context, Span span) {
    for (var told : context.getAllKeyValues()) {
      String name = told.getKey();
      switch (context.telemetry().typed(told)) {
        case Long it -> span.tag(name, it.longValue());
        case Double it -> span.tag(name, it.doubleValue());
        case Boolean it -> span.tag(name, it.booleanValue());
        case List<?> it -> span.tagOfStrings(name, it.stream().map(String::valueOf).toList());
        default -> span.tag(name, told.getValue());
      }
    }
  }
}
