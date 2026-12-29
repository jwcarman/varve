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
package org.jwcarman.varve.anthropic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Where Anthropic's client looks for credentials when nobody gives it any. If it finds none it says
 * nothing, and every call it makes is turned away.
 *
 * @param variables of the environment, by name
 * @param properties of the system, by name
 */
record Surroundings(UnaryOperator<String> variables, UnaryOperator<String> properties) {

  static final Surroundings REAL = new Surroundings(System::getenv, System::getProperty);

  /** Whether there is anything there at all. Only the client can say if it is any good. */
  boolean mayHaveCredentials() {
    return Stream.of(
                "ANTHROPIC_API_KEY",
                "ANTHROPIC_AUTH_TOKEN",
                "ANTHROPIC_PROFILE",
                "ANTHROPIC_FEDERATION_RULE_ID",
                "ANTHROPIC_CONFIG_DIR")
            .anyMatch(it -> said(variables, it).isPresent())
        || Stream.of("anthropic.apiKey", "anthropic.authToken")
            .anyMatch(it -> said(properties, it).isPresent())
        || Stream.of(
                said(properties, "user.home").map(it -> Path.of(it, ".config", "anthropic")),
                said(variables, "HOME").map(it -> Path.of(it, ".config", "anthropic")),
                said(variables, "APPDATA").map(it -> Path.of(it, "Anthropic")))
            .flatMap(Optional::stream)
            .anyMatch(Files::isDirectory);
  }

  private static Optional<String> said(UnaryOperator<String> source, String name) {
    return Optional.ofNullable(source.apply(name)).filter(it -> !it.isBlank());
  }
}
