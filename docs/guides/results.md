---
description: What each kind of result means, and which failures are worth another try.
---
# Results and Failures

`infer` returns an `InferenceResult`. A vendor's error is returned, not thrown.

| Result | What it means |
|---|---|
| `Answer` | the model is finished |
| `ToolCalls` | it wants something done first |
| `Truncated` | the answer ran out of room. Raise `withMaxOutputTokens`. |
| `Refusal` | the model or its vendor will not answer this. [End the turn as refused](context.md#when-a-turn-is-refused). |
| `Failure` | there is no answer |

## Failures

`Failure.kind()` says what is known, since that decides whether to try again:

| Kind | What it means |
|---|---|
| `PERMANENT` | the same request would fail the same way |
| `TRANSIENT` | it failed, and might not next time |
| `UNKNOWN` | nobody knows if the model answered. It may have, and been charged for. |

Varve never tries again by itself, and it turns off retries in the clients it makes. If you give the
Gemini or Bedrock provider a client of your own, that client's retries stay as you set them.

## What is thrown

A setting that cannot work, such as an unknown value for a vendor property, is an
`IllegalArgumentException`. Call `provider.validate(options)` when the application starts to find out
early.
