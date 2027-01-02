<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo/lockup-dark.svg">
    <img alt="Varve" src="docs/assets/logo/lockup.svg" width="420">
  </picture>
</h1>

[![CI](https://github.com/jwcarman/varve/actions/workflows/maven.yml/badge.svg)](https://github.com/jwcarman/varve/actions/workflows/maven.yml)
[![Maven Central](https://img.shields.io/maven-central/v/org.jwcarman.varve/varve-core)](https://central.sonatype.com/namespace/org.jwcarman.varve)
[![Javadoc](https://img.shields.io/badge/javadoc-API-blue)](https://jwcarman.org/varve/api/latest/)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Java](https://img.shields.io/badge/dynamic/xml?url=https://raw.githubusercontent.com/jwcarman/varve/main/pom.xml&query=//*[local-name()='java.release']/text()&label=Java&color=orange)](https://github.com/jwcarman/varve/blob/main/pom.xml)
[![CodeQL](https://github.com/jwcarman/varve/actions/workflows/codeql.yml/badge.svg)](https://github.com/jwcarman/varve/actions/workflows/codeql.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/jwcarman/varve/badge)](https://scorecard.dev/viewer/?uri=github.com/jwcarman/varve)

[![Maintainability Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_varve&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_varve)
[![Reliability Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_varve&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_varve)
[![Security Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_varve&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_varve)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_varve&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=jwcarman_varve)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_varve&metric=coverage)](https://sonarcloud.io/summary/new_code?id=jwcarman_varve)

One way to call a large language model from Java, whoever serves it.

You say what the model gets to know, in layers. Varve arranges them for the vendor so that what
changes least comes first, which is what makes prompt caching pay. What comes back is an answer,
tool calls, a refusal or a failure, as a type the compiler checks.

```java
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.anthropic.AnthropicProvider;

var provider = AnthropicProvider.of(config -> config.apiKey(key));

var result =
    provider.infer(
        InferenceContext.of("Answer in one sentence.", "Why is the sky blue?"),
        InferenceOptions.of(model));

switch (result) {
  case Answer answer -> System.out.println(answer.text());
  case ToolCalls wanted -> System.out.println("It wants " + wanted.calls());
  case Truncated cut -> System.out.println("It ran out of room: " + cut.text());
  case Refusal refusal -> System.out.println("It will not say: " + refusal.reason());
  case Failure failure -> System.out.println(failure.kind() + ": " + failure.reason());
}
```

A varve is one year's layers of sediment at the bottom of a lake: the same layers, in the same
order, every year.

## Modules

| Module | What it is for |
|---|---|
| `varve-core` | What an application writes against. It depends only on Micrometer's observations. |
| `varve-tool` | Tools that can be called, found by name |
| `varve-tool-annotation` | Tools made of annotated methods |
| `varve-tool-mcp` | The tools of an MCP server, whether it [speaks 2026-07-28 or an earlier version](https://jwcarman.org/varve/guides/getting-started/#tools-of-an-mcp-server) |
| `varve-jackson` | [Saves conversations as JSON](https://jwcarman.org/varve/guides/saving/) with Jackson 3 |
| `varve-jackson2` | The same, with Jackson 2 |
| `varve-jackson-mixins` | What the saved JSON looks like. Both bring it. |
| `varve-openai` | OpenAI's Chat Completions and Responses APIs, and the many servers that speak the first |
| `varve-anthropic` | Anthropic's Messages API |
| `varve-gemini` | Google's Interactions API |
| `varve-bedrock` | Amazon Bedrock's Converse API |
| `varve-spring-boot-starter` | What a Spring Boot application adds. It has no code of its own. |
| `varve-autoconfigure` | Providers by name, from an application's configuration. The starter brings it. |
| `varve-bom` | One version for all of them |

## Start

Varve needs Java 25. Add the module for your vendor:

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-anthropic</artifactId>
  <version>0.1.0</version>
</dependency>
```

- [Getting Started](https://jwcarman.org/varve/guides/getting-started/)
- [Metrics and Traces](https://jwcarman.org/varve/guides/observability/)
- [Documentation](https://jwcarman.org/varve/)

> **Varve is young.** Until 1.0, a new minor version may change the API. The
> [changelog](CHANGELOG.md) says what has changed.

## What it leaves to you

Varve makes one call each time it is asked. It does not run tools on its own, try again
or keep a conversation. It has no embeddings and no asynchronous calls, and does not
turn an answer into a Java object. [The documentation](https://jwcarman.org/varve/#what-it-leaves-to-you)
says what to do instead.

## Acknowledgements

Mutation testing runs on [PIT](https://pitest.org) with [Arcmutate](https://www.arcmutate.com),
which reports surviving mutants on every pull request. Arcmutate provides Varve's licence free
of charge. Thank you.

## License

[Apache License 2.0](LICENSE)
