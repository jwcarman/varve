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

import java.util.regex.Pattern;

/**
 * One labelled piece of a stratum.
 *
 * @param kind what it is, so that the model can tell one from another: {@code notebook}
 */
public record Section(String kind, String text) {

  private static final Pattern LOWERCASE_WORDS = Pattern.compile("[a-z][a-z0-9-]*");

  public Section {
    // It is written into a tag as it is, so it may not contain anything that would end one.
    if (!LOWERCASE_WORDS.matcher(kind).matches()) {
      throw new IllegalArgumentException("not lowercase words joined by hyphens: " + kind);
    }
    Check.required(text, "a section's text");
  }
}
