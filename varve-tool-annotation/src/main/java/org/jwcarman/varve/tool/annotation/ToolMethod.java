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
package org.jwcarman.varve.tool.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a tool of a method, for {@link AnnotatedTools}. What the model fills in are its parameters,
 * and each of them needs a description too.
 *
 * <p>It has to fill in every parameter, and every field of an object, that is not an {@code
 * Optional} or a {@code @Nullable}.
 *
 * <p>Jakarta Validation's constraints, such as {@code @Size}, limit what it may fill in. One that a
 * JSON schema has no way to say, such as {@code @Past}, keeps the method from being a tool.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolMethod {

  /** What the model is told that it does. */
  String value();

  /** What the model calls it, if not what the method is called. */
  String name() default "";
}
