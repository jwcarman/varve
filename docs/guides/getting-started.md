---
description: Ask a model a question, read what comes back, and let it call a tool.
---
# Getting Started

Varve needs Java 25. It has not been released yet, so build it first with `./mvnw install`.

Add the module for your vendor. It brings `varve-core` with it.

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-anthropic</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## Ask

```java
var provider = AnthropicProvider.of(config -> config.apiKey(key));

var context = InferenceContext.of("Answer in one sentence.", "Why is the sky blue?");
var result = provider.infer(context, InferenceOptions.of(model));
```

`model` is the vendor's own name for it. Make one provider and share it: it holds a connection pool.
Close it when the application stops.

## Read the result

`InferenceResult` is sealed, so a `switch` covers everything that can happen:

```java
switch (result) {
  case Answer answer -> System.out.println(answer.text());
  case ToolCalls wanted -> System.out.println("It wants " + wanted.calls());
  case Truncated cut -> System.out.println("It ran out of room: " + cut.text());
  case Refusal refusal -> System.out.println("It will not say: " + refusal.reason());
  case Failure failure -> System.out.println(failure.kind() + ": " + failure.reason());
}
```

Each has a `usage()`: the model, and the tokens that were read, written, cached and spent on
reasoning. A count the vendor did not give is empty, which is not the same as zero.

## Give it a tool

A tool is a name, a description and a JSON Schema for its arguments. Varve passes the model's request
on to you. Running the tool is your job.

```java
var weather =
    new Tool(
        "get_weather",
        "Says what the weather is like in a city now.",
        new Schema(
            """
            {"type": "object",
             "properties": {"city": {"type": "string"}},
             "required": ["city"],
             "additionalProperties": false}
            """));

var context =
    InferenceContext.of("Help people decide what to wear.", "Do I need a coat in Cincinnati?")
        .withTools(List.of(weather));

var result = provider.infer(context, options);
while (result instanceof ToolCalls wanted) {
  var results = wanted.calls().stream().map(call -> ToolResult.of(call, run(call))).toList();
  context = context.with(wanted.with(results));
  result = provider.infer(context, options);
}
```

Every call needs one result. For a tool that failed, use `ToolResult.failed(call, reason)` so that the
model knows. `call.arguments()` is JSON that nothing has checked against the schema.

A real loop needs a limit. On the last round, use
`options.withToolChoice(ToolChoice.ANSWER)` to ask for an answer without another call.

## Ask for an answer in a shape

```java
var options = InferenceOptions.of(model).withAnswer(new Schema(shape));
```

The answer's `text()` is then JSON. Check it before you trust it, because not every server enforces a
shape.

## Hear it as it is written

Pass a narrator, and it hears the words as they arrive. The whole result is still returned at the end.

```java
var result = provider.infer(context, options, System.out::print);
```
