---
description: Any number of providers, by name, from a Spring Boot application's configuration.
---
# Spring Boot

Add the starter, and the module of each vendor you use:

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-anthropic</artifactId>
  <version>0.1.0</version>
</dependency>
```

The starter has no code of its own. It brings `varve-autoconfigure`, which does what this page describes.

Each provider is an `InferenceProvider` bean named by its id. Ask for one by name, or for a
`Map<String, InferenceProvider>` of them all:

```java
import org.jwcarman.varve.InferenceProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
class Assistant {

  private final InferenceProvider provider;

  Assistant(@Qualifier("anthropic") InferenceProvider provider) {
    this.provider = provider;
  }
}
```

Model calls are reported to the application's `ObservationRegistry`, if it has one. See
[Metrics and Traces](observability.md).

## Presets

A preset needs no more than its key, or to be turned on:

| Id | Turned on by |
|---|---|
| `openai`, `anthropic`, `gemini`, `xai`, `openrouter`, `nvidia`, `groq`, `mistral`, `cerebras` | `<id>.api-key` |
| `bedrock`, `lmstudio`, `ollama` | `varve.providers.<id>.enabled=true` |

```yaml
anthropic:
  api-key: ${ANTHROPIC_API_KEY}

varve:
  providers:
    anthropic:
      timeout: 2m
      properties:
        "[anthropic.effort]": medium
    bedrock:
      enabled: true
      region: us-east-1
```

Bedrock takes its credentials from the usual places Amazon's client looks, unless you give it an
`api-key`. It takes its region from there too if you leave it out.

`enabled: false` always turns a provider off.

This is what each preset sets, besides who to name as the vendor. Anything you set yourself wins.

| Id | API | Where | Strict tools | Shape of an answer, with tools |
|---|---|---|---|---|
| `openai` | `openai-responses` | OpenAI | always | enforced |
| `anthropic` | `anthropic` | Anthropic | — | enforced |
| `gemini` | `gemini` | Google | — | told |
| `bedrock` | `bedrock` | your AWS region | — | enforced for Claude, told to others |
| `xai` | `openai-chat` | `https://api.x.ai/v1` | yes | enforced |
| `openrouter` | `openai-chat` | `https://openrouter.ai/api/v1` | yes | told |
| `nvidia` | `openai-chat` | `https://integrate.api.nvidia.com/v1` | yes | told |
| `groq` | `openai-chat` | `https://api.groq.com/openai/v1` | yes | told |
| `mistral` | `openai-chat` | `https://api.mistral.ai/v1` | yes | told |
| `cerebras` | `openai-chat` | `https://api.cerebras.ai/v1` | no | told |
| `lmstudio` | `openai-chat` | `http://localhost:1234/v1` | no | told |
| `ollama` | `openai-chat` | `http://localhost:11434/v1` | no | told |

A strict tool is one whose arguments the service makes fit their schema, for each tool that can be strict.
With tools, the presets that enforce the shape are `openai`, `anthropic` and `xai`, and `bedrock` for Claude. `gemini`
and all the others only tell the model the shape.
"Told" means that nothing guarantees the shape, so check the answer. [Model Compatibility](model-compatibility.md) says why
they differ. No preset names a model: that goes in each call's `InferenceOptions`.

If you point `openai` at another server, with `openai.base-url` or `varve.providers.openai.base-url`, that server
has to speak Responses. If it speaks only Chat Completions, say so:

```yaml
varve:
  providers:
    openai:
      wire: openai-chat
```

A preset's strict tools and told shapes belong to the API it comes with. If you change its `wire`, set
`openai.tools.strict` or `shape-in-instructions` yourself.

## Your own

Any other id is a provider of your own. Say which API it speaks:

```yaml
varve:
  providers:
    in-house:
      wire: openai-chat
      base-url: https://models.example.com/v1
      api-key: ${IN_HOUSE_KEY}
```

| Setting | What it is |
|---|---|
| `wire` | `openai-chat`, `openai-responses`, `anthropic`, `gemini` or `bedrock` |
| `base-url` | where it is. Needed for your own, except with `bedrock`. |
| `api-key` | its key. Needed for your own, except with `bedrock`. If it asks for none, any word will do. |
| `region` | only for `bedrock`, which needs it if it is your own |
| `vendor` | who is really behind it |
| `timeout` | how long a call may take |
| `shape-in-instructions` | only for `openai-chat`. On for `openrouter`, `nvidia`, `groq`, `mistral`, `cerebras`, `lmstudio` and `ollama`. See [Vendors](vendors.md#openai). |
| `properties` | the vendor's [properties](vendors.md#properties) |
