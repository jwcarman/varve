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
/**
 * Metrics and traces, named as OpenTelemetry's semantic conventions for generative AI name them.
 *
 * <p>An application gives a provider or a toolbox its {@link
 * io.micrometer.observation.ObservationRegistry}, and may register {@link
 * org.jwcarman.varve.observation.VarveMetrics} and {@link
 * org.jwcarman.varve.observation.VarveTracing} with it. The Spring Boot starter does all of that.
 * The rest is for whoever writes a provider or runs tools.
 *
 * <p>What was asked and answered is never reported.
 *
 * @see <a href="https://github.com/open-telemetry/semantic-conventions-genai">The conventions</a>
 */
package org.jwcarman.varve.observation;
