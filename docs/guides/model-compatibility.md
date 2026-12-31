---
description: What real models do with tools, answer shapes, reasoning and caching, and what Varve does about it.
---
# Model Compatibility

Varve is checked against real models, not only against made-up servers. This page says what those
checks turned up, since much of it is hard to find in a vendor's documentation.

!!! note "Measured on December 30, 2026"
    Most of these are a handful of runs, on one day, with one set of accounts. Models and services change.
    Treat a number here as a reason to test your own case, not as a benchmark.

## How each one did

Four checks, the same for everyone:

- **Arguments:** fill in nested objects, lists, maps, dates and optional fields.
- **Shape:** call a tool, then answer as JSON of a given shape.
- **Reasoning:** think, call a tool, and go on from there.
- **Memory:** hold a longer conversation, with token counts that add up, and read its beginning from a cache
  where the vendor promises that.

| Where | Models | Passed |
|---|---|---|
| OpenAI Responses | `gpt-6.2-sol` | 4 of 4 |
| OpenAI Chat Completions | `gpt-6.1-terra` | 3 of 3; reasoning does not apply |
| Anthropic | `claude-opus-5-6` | 4 of 4 |
| Gemini | `gemini-3.8-flash` | 4 of 4 |
| xAI | `grok-4.7` | 4 of 4 |
| Mistral | `mistral-large-4-0` | 4 of 4 |
| Cerebras | `gpt-oss-120b` | 4 of 4 |
| Groq | `openai/gpt-oss-120b` | 4 of 4, after trying again |
| Bedrock | Ergo 1.0, Mistral Large 3, Nemotron 3 Super, GPT-OSS 120B | 4 of 4 each |
| Bedrock | Claude Sonnet 4.6, Claude Haiku 4.5 | 4 of 4 each; Haiku was not asked to think |
| Bedrock | Nova 2 Lite | 3 of 4 |
| OpenRouter | Grok 4.7, Muse Spark 1.3, Mistral Large 4, Command A+ | 4 of 4 each |
| OpenRouter | Nemotron 3.5 Super | 3 of 4 |
| NVIDIA | Nemotron 3.5 Super | 3 of 4 |
| Ollama | `qwen4:35b-a3b` | 4 of 4 |

Nova was not run again after the last changes. What still fails is the model's own doing. Nova picked the wrong order to read. Nemotron 3.5 Super wrote
"None" in an optional field that it should have left empty.

## Tools and an enforced shape do not mix

This is the big one. An agent needs both: tools to call, and an answer that a program can read. Many services
let you ask for both in one request, and then the model often skips the tool and makes up an answer, or writes
something that is not JSON.

We asked Bedrock directly, without Varve, to look something up with a tool and then answer in a simple shape:

| Model on Bedrock | Shape enforced | Shape explained in words |
|---|---|---|
| Ergo 1.0 | 0 of 4 | 8 of 8 |
| Mistral Large 3 | 0 of 4 | 8 of 8 |
| Nemotron 3 Super | 0 of 4 | 8 of 8 |
| GPT-OSS 120B | 0 of 4 | 8 of 8 |
| Nova 2 Lite | rejects the request | 8 of 8 |

The wording matters. What worked was to put the shape in the instructions, say that tools come first, and
repeat at the very end that the answer is JSON and nothing else. Earlier wordings got JSON in a Markdown code
block, and once the schema itself as the answer.

**What Varve does:** it enforces the shape together with tools only for OpenAI, Anthropic, xAI, and Claude on
Bedrock. For the others it explains the shape, and takes away a code block around the answer. Without tools,
it enforces the shape for everyone.

**What you should do:** check the answer against your shape. Nothing guarantees it when the shape was only
explained. For a server of your own, turn this on with
[`shapeInInstructions()`](vendors.md#openai).

### So does Ollama

With the shape enforced, `qwen4:35b-a3b` never called the tool in four tries. It made up an order each time, such as
3 couches, or 10,000 chairs. With the shape explained it read the order, and was right, four times of four. The
`ollama` preset explains it.

### Gemini has the same trouble

With tools and an enforced shape, `gemini-3.8-flash` often went on calling tools, including ones that change
things, and never answered. It finished 1 of 4 times on the Interactions API and 2 of 8 on
`generateContent`, both called directly.

With the shape explained in the words above, on the Interactions API, it was right every time:

| Task | Right |
|---|---|
| One lookup | 16 of 16 |
| Two lookups, then sums and a nested shape | 16 of 16 |
| Two changes, each made exactly once | 16 of 16 |

Half of those runs also asked for JSON without giving a schema. It made no difference.

So that is what Varve's Gemini module does.

## Some models call tools that do not exist

On Groq, GPT-OSS answered by calling a tool named `json`, which nobody had offered. Groq rejects that. In one
run it happened on 2 of 3 tries at an answer in a shape.

**What Varve does:** it reports a `TRANSIENT` failure.

**What you should do:** try again. Varve never does so by itself. See
[Results and Failures](results.md#failures).

## "Compatible with OpenAI" has limits

Many services speak Chat Completions, each with habits of its own:

- **Mistral sends thoughts as a list.** Where OpenAI has a string, its reasoning models send a list of parts,
  and change to a string halfway through a streamed answer. Varve reads both.
- **Cerebras wants all tools strict or none.** It rejects a request in which only some are. Not every tool
  can be strict, so the Cerebras preset does not ask for it.
- **Command A+, a model from Cohere, failed through OpenRouter after a tool that returned nothing.** The error said only
  "Provider returned error". It stopped once Varve sent `(nothing)` in place of an empty result.
- **OpenAI itself refuses tools with reasoning** on Chat Completions. Use Responses for OpenAI's own models.

## Limits on what a model fills in

A tool can say that a number is from 1 to 12, or that a text is not blank. On December 31, 2026 we asked with a tool
that has limits of ten kinds. OpenAI, Anthropic, Gemini, Mistral, Groq, Cerebras, NVIDIA, xAI, everything we tried on
Bedrock, and most of what we tried on OpenRouter took it and filled it in correctly, once each. Two things to know:

- **Command A+ rejected the tool** through OpenRouter. The error said only "Provider returned error". Cohere's
  documentation says that it does not support most limits.
- **Grok takes a pattern for the whole text.** In JSON Schema, a pattern may match any part of it. With the pattern
  `[a-z]`, Grok writes one letter, and nothing says that anything is wrong. Varve's own patterns and those of
  `@Pattern` allow for that. If you write one in a schema or in `@Schema(pattern = "...")`, make it match all of the
  text, such as `^[a-z]+$`.

## Where you put things decides what is cached

With `gpt-6.2-sol` on Responses, text in the `instructions` field was never read from the cache in four turns.
The same text as the first `developer` message was: 5,444 of 5,465 tokens. Varve sends it as a message.

Mistral says that caching needs a `prompt_cache_key`, which Varve does not send. It still read 5,632 of
6,065 tokens from its cache on a second turn. Don't count on it.

## Claude on Bedrock

- **You may need to fill in a form.** Claude Sonnet 4.6, Haiku 4.5 and older models are refused until somebody
  has submitted Anthropic's use case form in the Bedrock console, once for each AWS account. Ours worked a few
  minutes later.
- **The first call can mislead you.** Before the form was filled in, one call was answered, and the next ones
  were refused.
- **Newer models need no form, but may be closed to you.** Ours said "not available for this account" for
  Sonnet 5.5 and Opus 5.5. AWS refers you to its sales team.
- **Sonnet 4.6 thinks only when told to.** Set `bedrock.thinking.type` to `ADAPTIVE`.
- **Haiku 4.5 rejects `bedrock.outputConfig.effort`.** It wants a number of tokens to think with, which Varve
  has no Bedrock property for.

## Good models make small mistakes

They write "None" for a value that is not there, send an object as a string, or use a plural where you
wanted a singular. Two things help:

- **Say it in the description.** We have seen no plural since we said "in one lower case word, in the singular".
- **Return the mistake to the model.** Varve's annotated methods answer with what did not fit, such as
  `/order: string found, object expected`, and Nemotron got it right on its next call.

## Run them yourself

The checks are in
[`varve-live-tests`](https://github.com/jwcarman/varve/tree/main/varve-live-tests), with the keys they need
and the models they use. They cost a little money, and run only when you ask.
