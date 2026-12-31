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
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import org.jwcarman.methodical.BoundParameter;
import org.jwcarman.methodical.MethodConfigurationException;
import org.jwcarman.methodical.MethodInvoker;
import org.jwcarman.methodical.ParameterInfo;
import org.jwcarman.methodical.ParameterResolver;
import org.jwcarman.methodical.ParameterResolver.Adapted;
import org.jwcarman.methodical.ParameterResolver.Binding;
import org.jwcarman.methodical.jackson3.Jackson3ParameterResolver;
import org.jwcarman.methodical.schema.JakartaValidationAnnotations;
import org.jwcarman.methodical.schema.JsonSchemas;
import org.jwcarman.methodical.schema.MethodSchemas;
import org.jwcarman.methodical.schema.OpenApiAnnotations;
import org.jwcarman.methodical.schema.validation.SchemaValidation;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.tool.Tool;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Makes tools of the methods of one object. */
final class MethodTools {

  private final Object target;
  private final List<ParameterResolver<? super ToolCall>> resolvers;
  private final ObjectMapper mapper;
  private final Adapted<Asked, JsonNode> json;
  private final MethodSchemas schemas;
  private final SchemaValidation<Asked> validation;

  MethodTools(
      Object target, List<ParameterResolver<? super ToolCall>> resolvers, ObjectMapper mapper) {
    this.target = target;
    this.resolvers = resolvers;
    this.mapper = mapper;
    this.json = new Jackson3ParameterResolver(mapper).from(Asked::arguments);
    this.schemas =
        MethodSchemas.builder(
                JsonSchemas.builder(mapper)
                    .annotations(new JakartaValidationAnnotations())
                    .annotations(new OpenApiAnnotations())
                    .requireProperties()
                    .build())
            .returnType(MethodTool.WRITTEN)
            .build();
    this.validation = SchemaValidation.of(schemas, json);
  }

  Tool tool(Method method) {
    var annotation = method.getAnnotation(ToolMethod.class);
    if (annotation.value().isBlank()) {
      throw unusable(method, "it has no description");
    }
    if (isPromise(method.getReturnType())) {
      throw unusable(method, "it has to wait for its result and return that");
    }
    var invoker = invoker(method);
    var arguments = invoker.parameters().stream().filter(it -> it.boundBy(json)).toList();
    arguments.forEach(argument -> requireName(method, argument));
    var schema = schemas.parameters(invoker, json);
    for (var argument : arguments) {
      var name = argument.info().name();
      if (schema.path("properties").path(name).path("description").asString("").isBlank()) {
        throw unusable(
            method,
            "its parameter "
                + name
                + " needs a @Schema(description = ...), or a resolver if the model is not to fill it"
                + " in");
      }
    }
    var name = annotation.name().isBlank() ? method.getName() : annotation.name();
    return new MethodTool(
        new ToolDescriptor(name, annotation.value(), schema(schema), output(invoker)),
        invoker,
        json,
        arguments.stream()
            .filter(BoundParameter::required)
            .map(argument -> argument.info().name())
            .toList(),
        mapper);
  }

  /** None if it says nothing, as it does for something that can be any JSON at all. */
  private Optional<Schema> output(MethodInvoker<Asked> invoker) {
    return schemas.returns(invoker).filter(shape -> !shape.isEmpty()).map(this::schema);
  }

  private Schema schema(JsonNode shape) {
    return new Schema(mapper.writeValueAsString(shape));
  }

  private MethodInvoker<Asked> invoker(Method method) {
    var builder = MethodInvoker.builder(method, target, Asked.class);
    resolvers.forEach(resolver -> builder.resolver(resolver.from(Asked::call)));
    builder
        .resolver(MethodTools::call)
        .resolver(json)
        .requireValues()
        .interceptorFactory(validation);
    try {
      return builder.build();
    } catch (MethodConfigurationException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    }
  }

  private static Optional<Binding<Asked>> call(ParameterInfo info) {
    return info.resolvedType() == ToolCall.class ? Optional.of(Asked::call) : Optional.empty();
  }

  private static boolean isPromise(Class<?> type) {
    return Future.class.isAssignableFrom(type) || CompletionStage.class.isAssignableFrom(type);
  }

  private static void requireName(Method method, BoundParameter argument) {
    var parameter = argument.info().parameter();
    if (!parameter.isNamePresent() && argument.info().name().equals(parameter.getName())) {
      throw unusable(method, "the names of its parameters are missing; compile with -parameters");
    }
  }

  private static IllegalArgumentException unusable(Method method, String why) {
    return new IllegalArgumentException(
        method.getDeclaringClass().getSimpleName()
            + "."
            + method.getName()
            + " cannot be a tool: "
            + why);
  }
}
