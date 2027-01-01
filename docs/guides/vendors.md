---
description: How to set up OpenAI, Anthropic, Gemini and Bedrock, and what is particular to each.
---
# Vendors

How real models behave behind each of these is in [Model Compatibility](model-compatibility.md).

Each vendor's module has a provider that is made in the same way:

```java
import java.time.Duration;
import org.jwcarman.varve.openai.OpenAiProperties;
import org.jwcarman.varve.openai.OpenAiReasoningEffort;
import org.jwcarman.varve.openai.OpenAiResponsesProvider;

var provider =
    OpenAiResponsesProvider.of(config ->
        config
            .apiKey(key)
            .timeout(Duration.ofMinutes(2))
            .property(OpenAiProperties.REASONING_EFFORT, OpenAiReasoningEffort.LOW));
```

`fromEnv()` uses what the vendor's client finds in the environment. `client(...)` uses a client you have
already made, which you also close.

## Which client each one needs

Each module is built and tested with one version of its vendor's Java client:

| Module | Client | Version |
|---|---|---|
| `varve-openai` | `com.openai:openai-java` | 5.12.1 |
| `varve-anthropic` | `com.anthropic:anthropic-java` | 3.27.0 |
| `varve-gemini` | `com.google.genai:google-genai` | 2.12.0 |
| `varve-bedrock` | `software.amazon.awssdk:bedrockruntime` | 2.61.8 |

Maven brings that one, unless your own build manages the client's version. An older one may compile and then
fail on every call with an error such as `NoSuchFieldError`, so do not go below this. Try a newer one before
you rely on it. `varve-bom` does not manage them. To see which you have:

```bash
mvn dependency:tree -Dincludes=com.openai,com.anthropic,com.google.genai,software.amazon.awssdk
```

## Properties

What only one vendor has a setting for is a property. Set it on a provider for every call, or on
`InferenceOptions` for one. The same names work in a configuration file.

A value that is not allowed is an error. A name Varve does not know is logged as a warning and never
sent. A call's options may hold the properties of several vendors, since each reads only its own.

## OpenAI

`OpenAiChatProvider` speaks Chat Completions, and `OpenAiResponsesProvider` speaks Responses.

For OpenAI's own models, use Responses. Since GPT-5.4, Chat Completions refuses tools unless
`openai.reasoning.effort` is `NONE`, and some models, such as `gpt-6.2-sol`, do not allow `NONE`. Such a
refusal is a permanent failure.

Many servers speak Chat Completions. Say where one is, and who is really behind it:

```java
var provider =
    OpenAiChatProvider.of(config ->
        config
            .apiKey("none")
            .baseUrl("http://localhost:1234/v1")
            .vendor("lmstudio")
            .shapeInInstructions());
```

`shapeInInstructions()` is for a server that cannot both offer tools and enforce the shape of an answer, or whose
models then make up an answer instead of calling a tool. When there are tools, the model is told the shape
instead, and a code block around its answer is taken away. Without tools, the shape is still enforced.

| Property | Values |
|---|---|
| `openai.reasoning.effort` | `NONE`, `MINIMAL`, `LOW`, `MEDIUM`, `HIGH`, `XHIGH`, `MAX` |
| `openai.reasoning.summary` | `AUTO`, `CONCISE`, `DETAILED`. Only for Responses. |
| `openai.tools.strict` | `true` or `false`. Only for Chat Completions, since Responses is always strict. |
| `openai.service_tier` | `AUTO`, `DEFAULT`, `FLEX`, `SCALE`, `PRIORITY`, `FAST`, `ULTRAFAST` |

## Anthropic

`AnthropicProvider` speaks Messages. It marks what can be cached, for five minutes unless told
otherwise.

Newer Claude models reject `ToolChoice.REQUIRED`, which is a permanent failure.

Claude can lose its reasoning if something before it changes, such as the tools. Anthropic then drops it and
answers anyway, and Varve logs a warning. There is none when you ask for `ToolChoice.ANSWER`, since Varve itself
leaves the tools out then.

A server that imitates Anthropic may not sign what its model thought. Varve leaves those thoughts out.

| Property | Values |
|---|---|
| `anthropic.thinking.type` | `ENABLED`, `DISABLED`, `ADAPTIVE`, `BETWEEN_TOOLS` |
| `anthropic.thinking.budget_tokens` | an integer |
| `anthropic.effort` | `LOW`, `MEDIUM`, `HIGH`, `XHIGH`, `MAX` |
| `anthropic.cache_control.ttl` | `FIVE_MINUTES`, `ONE_HOUR`, `DISABLED` |
| `anthropic.service_tier` | `AUTO`, `STANDARD_ONLY` |

## Gemini

`GeminiProvider` speaks the Interactions API, and asks Google not to store what is sent.

When there are tools, the model is told the shape of its answer instead of being made to answer in it, since
it otherwise often goes on calling tools and never answers. A code block around the answer is taken away.
Check what it answers. Without tools, the shape is enforced.

| Property | Values |
|---|---|
| `gemini.thinking_level` | `MINIMAL`, `LOW`, `MEDIUM`, `HIGH`, `XHIGH` |
| `gemini.thinking_summaries` | `AUTO`, `NONE` |
| `gemini.service_tier` | `FLEX`, `STANDARD`, `PRIORITY` |

## Bedrock

`BedrockProvider` speaks Converse. It needs a region, and either a Bedrock API key or credentials:

```java
var provider = BedrockProvider.of(config -> config.region("us-east-1").apiKey(key));
```

Converse cannot forbid tool calls. For `ToolChoice.ANSWER` the model is asked in words, and a call it
makes anyway is a transient failure.

Only Claude is made to answer in a shape while it has tools. Other models then make up an answer instead of
calling a tool, or reject the request, so they are told the shape instead. Check what they answer. Without
tools, the shape is enforced for every model, and one that cannot do it, such as Nova 2 Lite, rejects the
request.

Caching is off unless you turn it on, because some models reject a request that asks for it.

| Property | Values |
|---|---|
| `bedrock.inferenceConfig.temperature` | a number |
| `bedrock.inferenceConfig.topP` | a number |
| `bedrock.outputConfig.effort` | `LOW`, `MEDIUM`, `HIGH`, `XHIGH`, `MAX` |
| `bedrock.thinking.type` | `ADAPTIVE`, `DISABLED`. Only for Claude. |
| `bedrock.cachePoint.ttl` | `DISABLED`, `FIVE_MINUTES`, `ONE_HOUR` |
| `bedrock.serviceTier` | `DEFAULT`, `PRIORITY`, `FLEX`, `RESERVED` |
