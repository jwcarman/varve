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
import com.google.genai.gaos.models.interactions.InteractionSSEEvent;
import com.google.genai.gaos.models.interactions.InteractionSSEStreamEvent;
import com.google.genai.gaos.models.operations.CreateInteractionRequest;
import com.google.genai.gaos.utils.EventStream;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An answer as it arrives. The client throws whatever it likes when something is wrong with it, and
 * that must not be taken for a mistake of whoever listens.
 */
final class Pieces implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(Pieces.class);

  private final EventStream<InteractionSSEStreamEvent> events;

  Pieces(Client client, CreateInteractionRequest request) throws Broken {
    try {
      this.events = client.interactions.create(request).events();
    } catch (RuntimeException e) {
      throw new Broken(e);
    }
  }

  /** Nothing, once it is over. */
  Optional<InteractionSSEEvent> next() throws Broken {
    try {
      while (true) {
        var event = events.next();
        if (event.isEmpty()) {
          return Optional.empty();
        }
        if (event.get().data().isPresent()) {
          return event.get().data();
        }
      }
    } catch (IOException | RuntimeException e) {
      throw new Broken(e);
    }
  }

  /** By then the answer is here, or it is known why not. */
  @Override
  public void close() {
    try {
      events.close();
    } catch (IOException | RuntimeException e) {
      LOG.debug("could not close an answer that was already read", e);
    }
  }

  /** It cannot be read any further. */
  static final class Broken extends Exception {

    private static final long serialVersionUID = 1L;

    Broken(Exception why) {
      super(why);
    }

    Exception why() {
      return (Exception) getCause();
    }
  }
}
