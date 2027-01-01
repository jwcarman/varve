---
description: Testing code that uses Varve without calling a real model.
---
# Testing

Code that takes an `InferenceProvider` can be tested without a model, a key or a network. Varve has no test module, and
needs none: the interface has four methods. Write a provider that gives the results you choose, and remembers what it
was asked:

```java
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;

class ScriptedProvider implements InferenceProvider {

  private final Deque<InferenceResult> results;
  final List<InferenceContext> asked = new ArrayList<>();

  ScriptedProvider(InferenceResult... results) {
    this.results = new ArrayDeque<>(List.of(results));
  }

  @Override
  public String vendor() {
    return "scripted";
  }

  @Override
  public void validate(InferenceOptions options) {}

  @Override
  public InferenceResult infer(InferenceContext context, InferenceOptions options) {
    asked.add(context);
    return results.remove();
  }

  @Override
  public InferenceResult infer(
      InferenceContext context, InferenceOptions options, InferenceNarrator narrator) {
    var result = infer(context, options);
    if (result instanceof InferenceResult.Answer answer) {
      narrator.text(answer.text());
    }
    return result;
  }
}
```

Every result can be made with its constructor. `Usage.unreported("test")` is a usage without any counts. This tests the
`Chat` of [Getting Started](getting-started.md#keep-a-conversation-going):

```java
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.Usage;

class ChatTest {

  private static final Usage USAGE = Usage.unreported("test");

  @Test
  void showsTheModelWhatWasSaidBefore() {
    var provider =
        new ScriptedProvider(
            new Answer(List.of(new Text("Blue.")), USAGE),
            new Answer(List.of(new Text("Black.")), USAGE));
    var chat = new Chat(provider, InferenceOptions.of("test"));

    chat.say("What color is the sky?");
    chat.say("And at night?");

    assertEquals(1, provider.asked.getLast().history().size());
  }

  @Test
  void leavesOutWhatWasRefused() {
    var provider =
        new ScriptedProvider(
            new Refusal("not allowed", USAGE), new Answer(List.of(new Text("Blue.")), USAGE));
    var chat = new Chat(provider, InferenceOptions.of("test"));

    chat.say("Something it will not answer");
    chat.say("What color is the sky?");

    assertEquals(0, provider.asked.getLast().history().size());
  }
}
```

Test the other results as well, since a real vendor will give them sooner or later:

| To test | Return |
|---|---|
| a tool loop | `new ToolCalls(List.of(new ToolCall("c1", "get_weather", "{\"city\": \"Cincinnati\"}")), usage)`, then an `Answer` |
| trying again | `new Failure(Failure.Kind.TRANSIENT, "busy", usage)`, then an `Answer` |
| giving up | `new Failure(Failure.Kind.PERMANENT, "no such model", usage)` |
| running out of room | `new Truncated(List.of(new Text("It is")), usage)` |

A tool is an ordinary class, so call it directly: `tool.call(new ToolCall("c1", "get_weather", arguments))`.

What a real model does with your instructions and tools is another matter, and only a real call shows it. See
[Model Compatibility](model-compatibility.md).
