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

/**
 * Somebody who serves models. An application may have as many as it likes at once, even several
 * that are asked in the same way.
 *
 * <p>It makes one call each time it is asked. It never tries again: whoever asked is told what went
 * wrong, and knows better whether to.
 */
public interface InferenceProvider {

  /** Who is behind it, which may not be whoever designed the way it is asked. */
  String vendor();

  /**
   * Finds out now what would be wrong with asking like this, and mentions any property it does not
   * know.
   *
   * @throws IllegalArgumentException if a property has a value it cannot have
   */
  void validate(InferenceOptions options);

  /** Returns once the whole result is here. */
  InferenceResult infer(InferenceContext context, InferenceOptions options);

  /** The same, and the narrator hears the words as they arrive. */
  InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator);
}
