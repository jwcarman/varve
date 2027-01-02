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

import com.google.genai.Client;
import com.google.genai.gaos.models.interactions.CreateModelInteraction;
import com.google.genai.gaos.models.operations.CreateInteractionRequest;
import com.google.genai.gaos.models.operations.CreateInteractionRequestBody;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jwcarman.varve.Customizer;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.observation.InferenceObservation;
import org.jwcarman.varve.spi.Rendering;

/** Google's Gemini models, through its Interactions API. Google is asked to keep nothing. */
public final class GeminiProvider implements InferenceProvider, AutoCloseable {

  static final String VENDOR = "gcp.gemini";

  private final Client client;
  private final boolean ours;
  private final Map<String, String> properties;
  private final ObservationRegistry observations;
  private final Optional<String> url;

  GeminiProvider(
      Client client,
      boolean ours,
      Map<String, String> properties,
      ObservationRegistry observations,
      Optional<String> url) {
    this.client = client;
    this.ours = ours;
    this.properties = properties;
    this.observations = observations;
    this.url = url;
  }

  /** Whoever wants one says what is special about it, and nothing else. */
  public static GeminiProvider of(Customizer<GeminiProviderConfig> customizer) {
    return of(List.of(customizer));
  }

  /** In order, so that a later one may change what an earlier one said. */
  public static GeminiProvider of(List<Customizer<GeminiProviderConfig>> customizers) {
    var config = new GeminiProviderConfig();
    customizers.forEach(customizer -> customizer.customize(config));
    return config.build();
  }

  @Override
  public String vendor() {
    return VENDOR;
  }

  @Override
  public void validate(InferenceOptions options) {
    GeminiSettings.read(properties, options);
    GeminiSettings.warn(options.properties());
  }

  /** Leaves a client it was given alone. */
  @Override
  public void close() {
    if (ours) {
      client.close();
    }
  }

  @Override
  public InferenceResult infer(InferenceContext context, InferenceOptions options) {
    var settings = GeminiSettings.read(properties, options);
    var request = request(new GeminiRequests(settings).request(context, options, false));
    var seen = observation(options, settings);
    var reply = new Reply(options.model(), seen);
    return seen.observe(
        observations,
        () -> {
          try {
            client.interactions.create(request).interaction().ifPresent(reply::hear);
          } catch (RuntimeException e) {
            seen.errorType(GeminiFailures.name(e));
            return GeminiFailures.of(e, reply.usage());
          }
          return GeminiResults.read(reply, GeminiRequests.statesShape(context, options));
        });
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var settings = GeminiSettings.read(properties, options);
    var request = request(new GeminiRequests(settings).request(context, options, true));
    var seen = observation(options, settings).streamed();
    var reply = new Reply(options.model(), seen);
    boolean unfence = GeminiRequests.statesShape(context, options);
    var listener = unfence ? Rendering.unfenced(narrator) : narrator;
    return seen.observe(
        observations,
        () -> {
          try (var pieces = new Pieces(client, request)) {
            while (reply.status().isEmpty() && reply.error().isEmpty()) {
              var piece = pieces.next();
              if (piece.isEmpty()) {
                break;
              }
              reply.hear(piece.get(), listener);
            }
          } catch (Pieces.Broken e) {
            seen.errorType(GeminiFailures.name(e.why()));
            return GeminiFailures.of(e.why(), reply.usage());
          }
          return GeminiResults.read(reply, unfence);
        });
  }

  private InferenceObservation observation(InferenceOptions options, GeminiSettings settings) {
    var seen = settings.observation(options);
    url.ifPresent(seen::server);
    return seen;
  }

  private static CreateInteractionRequest request(CreateModelInteraction wanted) {
    return CreateInteractionRequest.builder()
        .body(CreateInteractionRequestBody.of(wanted))
        // Otherwise the client may ask again by itself.
        .automaticContinuation(false)
        .build();
  }
}
