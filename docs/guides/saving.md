# Saving a Conversation

Varve keeps nothing. If a conversation has to outlive your program, save its turns yourself, wherever you
like. `varve-jackson` writes them as JSON and reads them back:

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-jackson</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.jackson.VarveJacksonModule;
import tools.jackson.databind.json.JsonMapper;

var mapper = JsonMapper.builder().addModule(new VarveJacksonModule()).build();

String saved = mapper.writeValueAsString(turn);
Turn again = mapper.readValue(saved, Turn.class);
```

Spring Boot finds it by itself, so there the `JsonMapper` it gives you already knows how. So does any mapper built
with `findAndAddModules()`.

With Jackson 2, use `varve-jackson2` and `org.jwcarman.varve.jackson2.VarveJackson2Module` instead. Both write the same JSON, so what one
saved the other can read.

## What it looks like

```json
{
  "input": [{"type": "text", "text": "How many chairs are in order 12?"}],
  "ambient": [],
  "exchanges": [
    {
      "request": [{"type": "tool_call", "id": "c1", "tool": "readOrder", "arguments": "{\"orderNumber\":12}"}],
      "results": [{"callId": "c1", "content": [{"type": "text", "text": "37 chairs"}], "failed": false}],
      "ambient": []
    }
  ],
  "result": {"type": "answered", "content": [{"type": "text", "text": "37."}]}
}
```

| Of | `type` |
|---|---|
| Content | `text`, `commentary`, `tool_call`, `vendor_data`, `media` |
| How a turn ended | `answered`, `failed`, `refused` |
| An `InferenceResult` | `answer`, `tool_calls`, `truncated`, `refusal`, `failure` |

A later version of Varve will read what this one saved. The names stay as they are even if your mapper has a naming
strategy of its own, or if a class is renamed.

This is for a `Turn`, an `InferenceResult` and what is in them. An `InferenceContext` is made anew for each call, so
its JSON is not promised to stay the same.

## What to watch for

- **Save what the vendor sent back.** `vendor_data` holds the model's private reasoning, which some vendors want back.
  Do not take it out or change it.
- **Save the ambient sections** of a turn that is not over yet, or the model may lose what it was thinking.
- **Keep refused turns yourself.** An `InferenceContext` leaves them out of its history, so `context.history()` is not
  the whole record.
- **Tell Jackson what is in a bare list of content.** It cannot see that from a `List`, and leaves out every `type`.
  A list of turns is fine. For content, say so:

```java
mapper.writerFor(new TypeReference<List<Block>>() {}).writeValueAsString(blocks);
```
