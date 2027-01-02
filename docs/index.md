---
description: One way to call a large language model from Java, whoever serves it.
---
<div class="jw-hero" markdown>

<p class="jw-hero__logo">
  <img src="assets/logo/cut-v.svg#only-light" alt="" width="112" height="112">
  <img src="assets/logo/cut-v-dark.svg#only-dark" alt="" width="112" height="112">
</p>

# varve

<p class="jw-hero__tagline">One way to call a large language model, whoever serves it.</p>

</div>

A varve is one year's layers of sediment at the bottom of a lake: the same layers, in the same
order, every year. Varve does that with what a model gets to know.

You fill in the layers, called [strata](guides/context.md). Varve puts them in the order that
prompt caching rewards, in the form each vendor expects, and makes the call.

```java
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.anthropic.AnthropicProvider;

var provider = AnthropicProvider.of(config -> config.apiKey(key));

var result =
    provider.infer(
        InferenceContext.of("Answer in one sentence.", "Why is the sky blue?"),
        InferenceOptions.of(model));
```

!!! warning "Varve is young"
    Until 1.0, a new minor version may change the API. The
    [changelog](https://github.com/jwcarman/varve/blob/main/CHANGELOG.md) says what has changed.

## What you get

- **One API for OpenAI, Anthropic, Gemini and Bedrock**, and for the many servers that speak OpenAI's
  Chat Completions, such as LM Studio and Ollama.
- **A context with a place for everything**: instructions, tools, summaries, history, state, memory
  and the turn that is under way.
- **Results as types.** An answer, tool calls, a truncated answer, a refusal or a failure. A vendor's
  error is returned, not thrown.
- **Reasoning that survives.** What a vendor needs back between tool calls is kept and returned to that
  vendor.
- **Vendor settings with names and types**, checked before a call is made.
- **[Metrics and traces](guides/observability.md)** of every call, named as OpenTelemetry names them.

## What it leaves to you

Varve makes one call each time it is asked. What it does not do:

- **Run tools on its own.** Your code [answers each call](guides/getting-started.md#give-it-a-tool) and asks again.
- **Try again.** A `Failure` says [whether it is worth it](guides/results.md#failures).
- **Keep a conversation.** You [keep the turns](guides/getting-started.md#keep-a-conversation-going).
- **Call without waiting.** `infer` blocks, so [use a virtual thread](guides/getting-started.md#call-it-without-waiting).
- **Turn an answer into a Java object.** You [read its JSON](guides/getting-started.md#turn-the-answer-into-a-java-record).
- **Embeddings, or making pictures or speech.** Use the vendor's own Java client for those.

## Modules

| Module | What it is for |
|---|---|
| `varve-core` | what an application writes against |
| `varve-tool` | tools that can be called, found by name |
| `varve-tool-annotation` | tools made of annotated methods |
| `varve-tool-mcp` | [the tools of an MCP server](guides/getting-started.md#tools-of-an-mcp-server), up to 2025-11-25 or 2026-07-28 |
| `varve-jackson` | [saves conversations as JSON](guides/saving.md) with Jackson 3 |
| `varve-jackson2` | the same, with Jackson 2 |
| `varve-jackson-mixins` | what the saved JSON looks like; both bring it |
| `varve-openai` | OpenAI's Chat Completions and Responses APIs |
| `varve-anthropic` | Anthropic's Messages API |
| `varve-gemini` | Google's Interactions API |
| `varve-bedrock` | Amazon Bedrock's Converse API |
| `varve-spring-boot-starter` | what a Spring Boot application adds; it has no code of its own |
| `varve-autoconfigure` | providers by name, from an application's configuration; the starter brings it |
| `varve-bom` | one version for all of them |

Start with [Getting Started](guides/getting-started.md). To test what you write, see [Testing](guides/testing.md).
