# Changelog

All notable changes to Varve are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and Varve uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- **Metrics and traces** of every model call and tool call, through Micrometer, with the names, units and
  buckets of OpenTelemetry's semantic conventions for generative AI. Give a provider's config, or a `Toolbox`,
  an `ObservationRegistry`. The Spring Boot starter gives the application's to every provider it makes. See
  [Metrics and Traces](https://jwcarman.org/varve/guides/observability/).

### Changed

- `varve-core` needs `micrometer-observation`. It used to depend on nothing.
- The `mistral` preset names its vendor `mistral`, as the conventions do, and not `mistral_ai`. That is what
  `InferenceProvider.vendor()` returns.

## [0.1.0] - 2026-12-31

The first release. It needs Java 25.

### Added

- **`varve-core`**: `InferenceProvider`, a context in seven strata, and results that say whether the
  model answered, wants tools, ran out of room, refused or failed. A turn that was refused is left out of
  the history, whichever vendor is asked.
- **`varve-tool`**: `Tool`, something the model may ask for that can be called, `ToolSource`,
  tools that belong together, of which `only` and `filtered` keep some, and `Toolbox`, which finds the one a
  call names.
- **`varve-tool-annotation`**: `AnnotatedTools`, which makes tools of the methods that are a `@ToolMethod`. The
  model has to fill in every parameter, and every field of an object, that is not `Optional` or `@Nullable`.
  Jakarta Validation's constraints limit what it may fill in.
- **`varve-tool-mcp`**: `McpToolSource`, the tools of an MCP server, by way of either of the MCP Java SDK's sync
  clients: the one for servers up to 2025-11-25, and the one for 2026-07-28, an API the SDK says may still change
  until its 3.0.
- **`varve-jackson`** and **`varve-jackson2`**: `VarveJacksonModule` and `VarveJackson2Module`, which save turns and
  results as JSON and read them back. Both write the same, which later versions will read. What it looks like is in
  **`varve-jackson-mixins`**, which both bring.
- **`varve-openai`**: Chat Completions and Responses, which is told the shape of a tool's result if a
  `ToolDescriptor` has one.
- **`varve-anthropic`**: Messages.
- **`varve-gemini`**: Interactions.
- **`varve-bedrock`**: Converse.
- **`varve-autoconfigure`**: any number of providers, by name, from a Spring Boot application's configuration.
- **`varve-spring-boot-starter`**: brings that, and Spring Boot.
- **`varve-bom`**: one version for every module.

[Unreleased]: https://github.com/jwcarman/varve/compare/0.1.0...HEAD
[0.1.0]: https://github.com/jwcarman/varve/releases/tag/0.1.0
