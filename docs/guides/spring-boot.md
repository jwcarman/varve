---
description: Any number of providers, by name, from a Spring Boot application's configuration.
---
# Spring Boot

Add the starter, and the module of each vendor you use:

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-spring-boot-starter</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-anthropic</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

The starter has no code of its own. It brings `varve-autoconfigure`, which does what this page describes.

Each provider is an `InferenceProvider` bean named by its id. Ask for one by name, or for a
`Map<String, InferenceProvider>` of them all.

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
| `state-shapes` | only for `openai-chat`. On for `openrouter`, `nvidia`, `groq`, `mistral`, `cerebras` and `lmstudio`. See [Vendors](vendors.md#openai). |
| `properties` | the vendor's [properties](vendors.md#properties) |
