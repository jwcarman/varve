---
description: The seven strata of a context, why they are in that order, and what goes in each.
---
# The Context

Everything a model gets to know is in an `InferenceContext`. It has seven strata. What changes least
comes first.

| Stratum | What goes in it | When it changes |
|---|---|---|
| `instructions` | what the model is for, and how to behave | with a new version of the application |
| `tools` | what it may ask for | with a new version of the application |
| `summaries` | what stands in for turns too old to include | now and then |
| `history` | turns that are over, oldest first | once a turn |
| `state` | how things stand, whatever the input is | once a turn |
| `memory` | what was recalled because it bears on the input | once a turn |
| `activeTurn` | the turn that needs a result | with every call |

Vendors charge much less for the beginning of a request they have seen before. A change early in a
request makes everything after it new, so the order matters.

```java
var context =
    InferenceContext.of(instructions, input)
        .withTools(tools)
        .withSummaries(List.of(new Section("last-month", summary)))
        .withHistory(earlierTurns)
        .withState(List.of(new Section("notebook", index)))
        .withMemory(List.of(new Section("preference", "Prefers trains to planes.")));
```

A `Section` is labelled text. Its kind tells the model what it is looking at.

## While a turn is under way

Keep everything before the active turn as it was until the turn is over. Add each round of tool calls
with `context.with(exchange)`. Some models lose their reasoning if anything before it has changed.

## What is true only now

The time, or a plan that changes as the work goes on, is *ambient*. It belongs to the active turn:

```java
context = context.withAmbient(List.of(new Section("clock", now)));
```

It is kept with the newest thing in the turn and stays there. A section that has not changed is not
sent again. If something is no longer so, say so: the model can still see what it was told before.
None of it is sent once the turn is over.

If you save a turn between calls, save it with its ambient sections.

## When a turn is over

End it, and add it to the history:

```java
var finished = context.activeTurn().ended(new Answered(answer.content()));
```

Use `new Failed()` for a turn that never had an answer, and `new Refused()` for one the vendor would
not accept.

Keep the blocks of an answer as they came. Some are `VendorData`, such as a model's private reasoning,
which only its own vendor can read. The others leave it out, so one history works with all of them.
