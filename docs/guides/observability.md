---
description: The metrics and traces Varve reports through Micrometer, named as OpenTelemetry's conventions for generative AI name them.
---
# Metrics and Traces

Varve reports every model call and tool call to a [Micrometer](https://micrometer.io/) `ObservationRegistry`.
The names, units and buckets are those of OpenTelemetry's
[semantic conventions for generative AI](https://github.com/open-telemetry/semantic-conventions-genai), so a
dashboard made for them works as it is. OpenTelemetry still marks those conventions as in development. When they
change, a new version of Varve will follow.

This is in Varve 0.2.0 and later.

Varve does not report what was asked and answered, or what a tool was given and returned. But errors can quote any of
it, and as the conventions ask, a span has the error's message:

- **A model call that failed** has the vendor's reason, which may quote the request.
- **A tool that threw something** has the exception, with its message and stack trace. A tool that returns a failed
  result instead does not have its text reported.

Metrics never have the message, only `error.type`.

## In Spring Boot

The [starter](spring-boot.md) gives your application's registry to every provider it makes. Add
`spring-boot-starter-actuator` for metrics, and `spring-boot-starter-opentelemetry` for traces as well.

Your application makes its own toolboxes, so give it to them yourself:

```java
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.jwcarman.varve.tool.Tool;
import org.jwcarman.varve.tool.Toolbox;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Tools {

  @Bean
  Toolbox toolbox(List<Tool> tools, ObservationRegistry registry) {
    return Toolbox.of(tools).withObservations(registry);
  }
}
```

If you send metrics with OTLP, set this, because Micrometer sends milliseconds otherwise and the conventions ask for
seconds:

```yaml
management:
  otlp:
    metrics:
      export:
        base-time-unit: seconds
```

Prometheus gets seconds anyway.

## Anywhere else

Say where to report. With no registry, or an empty one, nothing is reported:

```java
import org.jwcarman.varve.anthropic.AnthropicProvider;
import org.jwcarman.varve.tool.Toolbox;

var provider = AnthropicProvider.of(config -> config.apiKey(key).observations(registry));
var toolbox = Toolbox.of(tools).withObservations(registry);
```

The registry decides what becomes of it. Put `VarveMetrics` and `VarveTracing` ahead of Micrometer's own handlers:

```java
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.ObservationHandler.FirstMatchingCompositeObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingReceiverTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import org.jwcarman.varve.observation.VarveMetrics;
import org.jwcarman.varve.observation.VarveTracing;

var registry = ObservationRegistry.create();
registry
    .observationConfig()
    .observationHandler(
        new FirstMatchingCompositeObservationHandler(
            new VarveMetrics(meterRegistry),
            DefaultMeterObservationHandler.builder(meterRegistry).build()))
    .observationHandler(
        new FirstMatchingCompositeObservationHandler(
            new VarveTracing(tracer, propagator),
            new PropagatingSenderTracingObservationHandler<>(tracer, propagator),
            new PropagatingReceiverTracingObservationHandler<>(tracer, propagator),
            new DefaultTracingObservationHandler(tracer)));
```

Without `VarveMetrics` you get only how long calls took, and no token counts. Without `VarveTracing` the numbers on a
span are text. They need `micrometer-core` and `micrometer-tracing`, which `varve-core` does not bring.

## Model calls

Each has a span of kind `CLIENT`, named `chat` and the model, such as `chat claude-opus-5-6`. Whatever else the
vendor's client or your application reports during the call is inside it.

| Metric | What it is |
|---|---|
| `gen_ai.client.inference.duration` | how long the call took, in seconds |
| `gen_ai.client.inference.time_to_first_chunk` | when the first piece of an answer came, in seconds. Only when listening. |
| `gen_ai.client.inference.time_per_output_chunk` | how long each later piece took, in seconds. Only when listening. |
| `gen_ai.client.inference.operation.input_tokens` | the input tokens of each call, as a histogram |
| `gen_ai.client.inference.operation.output_tokens` | the output tokens of each call, as a histogram |
| `gen_ai.client.inference.usage.input_tokens` | all input tokens so far |
| `gen_ai.client.inference.usage.output_tokens` | all output tokens so far |
| `gen_ai.client.inference.usage.cache_read.input_tokens` | those of the input that came from a cache |
| `gen_ai.client.inference.usage.cache_write.input_tokens` | those of the input that were put into one |
| `gen_ai.client.inference.usage.reasoning.output_tokens` | those of the output that were reasoning |

What a vendor does not count is left out, and never guessed or reported as zero.

The metrics have these tags, and so does the span:

| Tag | What it is |
|---|---|
| `gen_ai.operation.name` | `chat` |
| `gen_ai.provider.name` | the provider's `vendor()`, such as `openai` or `aws.bedrock` |
| `gen_ai.request.model` | the model you asked for |
| `gen_ai.response.model` | the model that answered, if the vendor says. Bedrock does not. |
| `gen_ai.response.service_tier` | the tier it was served at, if the vendor says |
| `server.address`, `server.port` | where the vendor is. Missing for a Gemini `Client` of your own, or one from the environment. |
| `error.type` | what went wrong: the vendor's code, the HTTP status, or the class of an exception. Missing if nothing did. |

Those that count all tokens so far also have `gen_ai.token.modality`, except the one for reasoning. It is always
`unknown`, because Varve cannot tell which tokens were text and which were pictures. The two about pieces have no
`error.type`.

These are only on the span, if they are known:

- `gen_ai.request.max_tokens`, `gen_ai.request.reasoning.level`, `gen_ai.request.service_tier`,
  `gen_ai.request.temperature` and `gen_ai.request.top_p`, as they were sent
- `gen_ai.request.stream`, when listening
- `gen_ai.output.type`, which is `json` if you asked for a shape
- `gen_ai.response.id`, `gen_ai.response.finish_reasons` and `gen_ai.response.time_to_first_chunk`
- `gen_ai.usage.input_tokens`, `gen_ai.usage.output_tokens`, `gen_ai.usage.cache_read.input_tokens`,
  `gen_ai.usage.cache_write.input_tokens` and `gen_ai.usage.reasoning.output_tokens`
- `openai.api.type`, which is `chat_completions` or `responses`

A `Failure` is an error, though nothing was thrown. A `Refusal` is one only if the vendor sent it as an error. A
`Truncated` answer is not one, and its finish reason says why it stopped.

## Tool calls

Each call to a tool in a `Toolbox` has a span, such as `execute_tool search`, with the id of the call and the tool's
description, and is counted in `gen_ai.execute_tool.duration`, in seconds. That has the tags `gen_ai.tool.name`,
`gen_ai.tool.type`, which is `function`, and `error.type` if the tool threw something or said that it failed.

If a model makes up the name of a tool, nothing is reported, or it could make up any number of metrics.

## Say whose call it is

Varve does not know which agent or conversation a call is for. The conventions have names for both, and your
application can add them:

```java
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.jwcarman.varve.observation.InferenceObservation;

class WhoseCall implements ObservationFilter {

  static final ScopedValue<String> AGENT = ScopedValue.newInstance();

  @Override
  public Observation.Context map(Observation.Context context) {
    if (context instanceof InferenceObservation && AGENT.isBound()) {
      context.addLowCardinalityKeyValue(KeyValue.of("gen_ai.agent.name", AGENT.get()));
    }
    return context;
  }
}
```

Spring Boot finds it if it is a bean. Anywhere else, give it to
`registry.observationConfig().observationFilter(...)`. A tag for which there can be many values, such as
`gen_ai.conversation.id`, goes in `addHighCardinalityKeyValue`, which puts it on spans only.

## In a provider of your own

Make an `InferenceObservation` for each call, say what you know of it, and make the call in it:

```java
import org.jwcarman.varve.observation.InferenceObservation;

var seen = new InferenceObservation(vendor(), options).server("https://models.example.com/v1");
return seen.observe(registry, () -> {
  var reply = ask(context, options);
  seen.responseId(reply.id());
  seen.finishReason(reply.stopReason());
  return read(reply);
});
```
