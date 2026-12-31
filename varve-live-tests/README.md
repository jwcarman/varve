# Live tests

The same five checks against each vendor's real models:

- It calls a tool, then answers in the shape it was asked for.
- What it thought goes back to it with a tool's result.
- It fills in the arguments of annotated methods: nested objects, lists, maps, dates and what is optional.
- It takes a tool with limits, such as `@Min`, `@Size` and `@Pattern`, and keeps to them.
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
| Gemini | `GEMINI_API_KEY` | `gemini-3.8-flash`, or `-Dlive.gemini.model=...` |
| Bedrock | `AWS_BEARER_TOKEN_BEDROCK` and `AWS_REGION` | Ergo 1.0, Mistral Large 3, Nemotron 3 Super and GPT-OSS 120B, or `-Dlive.bedrock.model=...` with commas between them |
| Grok | `XAI_API_KEY` | `grok-4.7`, or `-Dlive.xai.model=...` |
| Groq | `GROQ_API_KEY` | `openai/gpt-oss-120b`, or `-Dlive.groq.model=...` |
| NVIDIA | `NVIDIA_API_KEY` | `nvidia/nemotron-3.5-super-vl-120b-a12b`, or `-Dlive.nvidia.model=...` |
| Mistral | `MISTRAL_API_KEY` | `mistral-large-4-0`, or `-Dlive.mistral.model=...` |
| Cerebras | `CEREBRAS_API_KEY` | `gpt-oss-120b`, or `-Dlive.cerebras.model=...` |
| OpenRouter | `OPENROUTER_API_KEY` | Grok 4.7, Muse Spark 1.3, Mistral Large 4, Nemotron 3.5 Super and Command A+, or `-Dlive.openrouter.model=...` with commas between them |

From Grok on, each is set up by its Spring Boot preset. Only Grok and Groq are expected to read from a cache.

OpenRouter chooses who serves a model. For a model that a company in China also serves, a request may go there.

OpenAI's Chat Completions only allows tools with reasoning off, so its model must be one that can turn it off, and the
check of reasoning is left out.

Bedrock also takes AWS credentials: `AWS_ACCESS_KEY_ID` and what goes with it, or `AWS_PROFILE`. One of these has to
be set, so that nothing is ever charged to a default profile.

For Claude on Bedrock, name it: `-Dlive.bedrock.model=global.anthropic.claude-sonnet-4-6`. For that one and older ones, somebody has to
fill in a form in the Bedrock console once for the AWS account. Newer ones need no form, but are not open to every account.

A call that fails in a way that may pass, such as a rate limit, is tried again up to three times over two minutes.

What each model said, and what it used, is in the output.

LM Studio costs nothing, so it needs only the name of a model it has:

```bash
./mvnw -pl varve-live-tests -am test -Dlive.lmstudio.model=qwen/qwen4-35b-a3b -Dtest='LmStudioLiveTest' -Dsurefire.failIfNoSpecifiedTests=false
```

So does Ollama:

```bash
./mvnw -pl varve-live-tests -am test -Dlive.ollama.model=qwen4:35b-a3b -Dtest='OllamaLiveTest' -Dsurefire.failIfNoSpecifiedTests=false
```

It is told the shape of its answer. To see whether a model can be made to keep to it while it has tools, add
`-Dlive.ollama.shape-in-instructions=false`. Qwen 4 could not: it made up an order instead of reading it.
