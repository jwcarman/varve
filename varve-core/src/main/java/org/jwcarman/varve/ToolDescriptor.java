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

import java.util.Objects;
import java.util.Optional;

/**
 * Something the model may ask for. Varve only passes the wish on, and never does it.
 *
 * @param output the shape of its result, if that is always JSON as one piece of text when it does
 *     not fail. Only a vendor that has a place for it is told.
 */
public record ToolDescriptor(
    String name, String description, Schema arguments, Optional<Schema> output) {
  public ToolDescriptor {
    Check.required(name, "a tool's name");
    Check.required(description, "a tool's description");
    Objects.requireNonNull(arguments, "arguments");
    Objects.requireNonNull(output, "output");
  }

  public ToolDescriptor(String name, String description, Schema arguments) {
    this(name, description, arguments, Optional.empty());
  }

  public ToolDescriptor withOutput(Schema shape) {
    return new ToolDescriptor(name, description, arguments, Optional.of(shape));
  }
}
