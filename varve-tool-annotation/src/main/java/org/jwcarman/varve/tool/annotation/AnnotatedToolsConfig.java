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

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jwcarman.methodical.ParameterResolver;
import org.jwcarman.varve.Block.ToolCall;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** What there is to say about how methods become tools. */
public final class AnnotatedToolsConfig {

  private final List<ParameterResolver<? super ToolCall>> resolvers = new ArrayList<>();
  private ObjectMapper mapper = JsonMapper.shared();

  AnnotatedToolsConfig() {}

  /**
   * Supplies parameters the model never hears of, such as an idempotency key. The first one that
   * wants a parameter gets it, and what none of them wants is for the model to fill in.
   */
  public AnnotatedToolsConfig resolver(ParameterResolver<? super ToolCall> resolver) {
    resolvers.add(Objects.requireNonNull(resolver, "resolver"));
    return this;
  }

  /** Reads the arguments, writes the results, and says what they look like. */
  public AnnotatedToolsConfig mapper(ObjectMapper mapper) {
    this.mapper = Objects.requireNonNull(mapper, "mapper");
    return this;
  }

  AnnotatedTools build(Object target) {
    var methods = new MethodTools(target, List.copyOf(resolvers), mapper);
    var tools =
        annotated(target.getClass()).stream()
            .map(methods::tool)
            // Java promises no order, and a model's cache needs one.
            .sorted(Comparator.comparing(tool -> tool.descriptor().name()))
            .toList();
    if (tools.isEmpty()) {
      throw new IllegalArgumentException(
          "no method of " + target.getClass().getName() + " is a @ToolMethod");
    }
    return new AnnotatedTools(tools);
  }

  /**
   * Its own and what it inherits, unless it overrides that. A proxy's class has none itself, but
   * what it extends does.
   */
  private static List<Method> annotated(Class<?> type) {
    Map<String, Method> found = new LinkedHashMap<>();
    for (Class<?> each = type; each != null; each = each.getSuperclass()) {
      var methods =
          Arrays.stream(each.getDeclaredMethods())
              .filter(method -> method.isAnnotationPresent(ToolMethod.class))
              .collect(Collectors.partitioningBy(Method::isBridge));
      var written = methods.get(false);
      written.forEach(method -> found.putIfAbsent(signature(method), method));
      // Where the types differ, Java adds a method that has those of the overridden one.
      methods
          .get(true)
          .forEach(bridge ->
              written.stream()
                  .filter(method -> standsInFor(bridge, method))
                  .findFirst()
                  .ifPresent(method -> found.putIfAbsent(signature(bridge), method)));
    }
    return found.values().stream().distinct().toList();
  }

  private static String signature(Method method) {
    return method.getName() + Arrays.toString(method.getParameterTypes());
  }

  private static boolean standsInFor(Method bridge, Method method) {
    var wide = bridge.getParameterTypes();
    var narrow = method.getParameterTypes();
    return bridge.getName().equals(method.getName())
        && wide.length == narrow.length
        && IntStream.range(0, wide.length).allMatch(i -> wide[i].isAssignableFrom(narrow[i]));
  }
}
