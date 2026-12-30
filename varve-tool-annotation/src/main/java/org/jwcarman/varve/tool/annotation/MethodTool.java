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

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jwcarman.methodical.MethodInvoker;
import org.jwcarman.methodical.ParameterInfo;
import org.jwcarman.methodical.ParameterResolutionException;
import org.jwcarman.methodical.ParameterResolver;
import org.jwcarman.methodical.schema.validation.SchemaViolationException;
import org.jwcarman.specular.TypeRef;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A method, as a tool.
 *
 * @param json takes what the model filled in
 * @param required the arguments that have to be there
 */
record MethodTool(
    ToolDescriptor descriptor,
    MethodInvoker<Asked> invoker,
    ParameterResolver<Asked> json,
    List<String> required,
    ObjectMapper mapper)
    implements Tool {

  /** Enough to go on. A long list can have thousands. */
  private static final int MOST_VIOLATIONS = 20;

  private static final TypeRef<?> ANYTHING = TypeRef.of(Object.class);
  private static final TypeRef<?> NOTHING = TypeRef.of(Void.class);

  /**
   * What {@link #result} always writes as JSON for a method that returns this, or {@code Void} if
   * it may do something else.
   */
  static final UnaryOperator<TypeRef<?>> WRITTEN = MethodTool::written;

  @Override
  public ToolResult call(ToolCall call) {
    var arguments = read(call);
    if (!arguments.isObject()) {
      return ToolResult.failed(call, "The arguments are not a JSON object.");
    }
    var missing = required.stream().filter(name -> !arguments.hasNonNull(name)).toList();
    if (!missing.isEmpty()) {
      return ToolResult.failed(call, "Missing: " + String.join(", ", missing) + ".");
    }
    try {
      return result(call, invoker.invoke(new Asked(call, arguments)));
    } catch (ParameterResolutionException e) {
      if (e.resolver().filter(json::equals).isEmpty()) {
        // Of a value that the application supplies, which the model knows nothing about.
        throw e;
      }
      return ToolResult.failed(call, reason(e));
    } catch (SchemaViolationException e) {
      if (!e.method().equals(invoker.method())) {
        // Of something that a resolver called, which the model knows nothing about.
        throw e;
      }
      return ToolResult.failed(call, reason(e));
    }
  }

  /**
   * With what Jackson says of it, but not where it was in the JSON, which is no help to a model.
   */
  private static String reason(ParameterResolutionException e) {
    if (e.getCause() instanceof JacksonException cause) {
      var name = e.parameter().map(ParameterInfo::name).orElse("");
      return "The argument " + name + " cannot be used: " + cause.getOriginalMessage();
    }
    return e.getMessage();
  }

  private static String reason(SchemaViolationException e) {
    return e.violations().stream()
        .limit(MOST_VIOLATIONS)
        .map(violation -> violation.pointer() + ": " + violation.message())
        .collect(Collectors.joining("\n", "The arguments do not fit:\n", ""));
  }

  private JsonNode read(ToolCall call) {
    try {
      return mapper.readTree(call.arguments());
    } catch (JacksonException _) {
      return mapper.missingNode();
    }
  }

  private ToolResult result(ToolCall call, Object returned) {
    return switch (returned) {
      case null -> ToolResult.of(call, List.of());
      case Optional<?> optional -> result(call, optional.orElse(null));
      case ToolResult result -> result;
      case CharSequence text -> ToolResult.of(call, text.toString());
      case ToolResultContent content -> ToolResult.of(call, List.of(content));
      case Collection<?> several when isContent(several) ->
          ToolResult.of(call, several.stream().map(ToolResultContent.class::cast).toList());
      default -> ToolResult.of(call, mapper.writeValueAsString(returned));
    };
  }

  private static TypeRef<?> written(TypeRef<?> returned) {
    var type = returned.erasure();
    if (type == Optional.class) {
      return written(returned.typeArgument(Optional.class, 0).orElse(ANYTHING));
    }
    if (Iterable.class.isAssignableFrom(type)) {
      var each = returned.typeArgument(Iterable.class, 0).orElse(ANYTHING);
      return mayBeContent(each.erasure()) ? NOTHING : returned;
    }
    return mayBeContent(type) || mayBeText(type) || type == ToolResult.class ? NOTHING : returned;
  }

  private static boolean mayBeContent(Class<?> type) {
    return ToolResultContent.class.isAssignableFrom(type) || type.isAssignableFrom(Text.class);
  }

  private static boolean mayBeText(Class<?> type) {
    return CharSequence.class.isAssignableFrom(type) || type.isAssignableFrom(String.class);
  }

  private static boolean isContent(Collection<?> several) {
    return !several.isEmpty() && several.stream().allMatch(ToolResultContent.class::isInstance);
  }
}
