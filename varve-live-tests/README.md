# Live tests

The same four checks against each vendor's real models:

- It calls a tool, then answers in the shape it was asked for.
- What it thought goes back to it with a tool's result.
- It fills in the arguments of annotated methods: nested objects, lists, maps, dates and what is optional.
- It reads the beginning of a longer conversation from a cache, and the usage adds up.

They cost money, so they run only if you ask, and only for vendors whose key is set. CI compiles them, but never
runs them.

```bash
./mvnw -pl varve-live-tests -am test -Dlive=true -Dtest='*LiveTest' -Dsurefire.failIfNoSpecifiedTests=false
```

For one vendor, say `-Dtest='AnthropicLiveTest'`.

| Vendor | Key | Model, unless you say another |
|---|---|---|
| OpenAI Responses | `OPENAI_API_KEY` | `gpt-6.2-sol`, or `-Dlive.openai.model=...` |
| OpenAI Chat Completions | `OPENAI_API_KEY` | `gpt-6.1-terra`, or `-Dlive.openai-chat.model=...` |
| Anthropic | `ANTHROPIC_API_KEY` | `claude-opus-5-6`, or `-Dlive.anthropic.model=...` |
| Bedrock | `AWS_BEARER_TOKEN_BEDROCK` and `AWS_REGION` | `global.anthropic.claude-sonnet-5-5`, or `-Dlive.bedrock.model=...` |

Chat Completions only allows tools with reasoning off, so its model must be one that can turn it off, and the
check of reasoning is left out.

Bedrock also takes AWS credentials: `AWS_ACCESS_KEY_ID` and what goes with it, or `AWS_PROFILE`. One of these has to
be set, so that nothing is ever charged to a default profile.

What each model said, and what it used, is in the output.

LM Studio costs nothing, so it needs only the name of a model it has:

```bash
./mvnw -pl varve-live-tests -am test -Dlive.lmstudio.model=qwen/qwen4-35b-a3b -Dtest='LmStudioLiveTest' -Dsurefire.failIfNoSpecifiedTests=false
```
