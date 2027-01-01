---
description: Ask a model a question, read what comes back, and let it call a tool.
---
# Getting Started

Varve needs Java 25. Add the module for your vendor. It brings `varve-core` with it.

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-anthropic</artifactId>
  <version>0.1.0</version>
</dependency>
```

With several modules, import `varve-bom` instead, and leave the version out of each of them:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.jwcarman.varve</groupId>
      <artifactId>varve-bom</artifactId>
      <version>0.1.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
```

## Ask

```java
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.anthropic.AnthropicProvider;

var provider = AnthropicProvider.of(config -> config.apiKey(key));

var context = InferenceContext.of("Answer in one sentence.", "Why is the sky blue?");
var result = provider.infer(context, InferenceOptions.of(model));
```

`model` is the vendor's own name for it. Make one provider and share it: it holds a connection pool.
Close it when the application stops.

## Read the result

`InferenceResult` is sealed, so a `switch` covers everything that can happen:

```java
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;

switch (result) {
  case Answer answer -> System.out.println(answer.text());
  case ToolCalls wanted -> System.out.println("It wants " + wanted.calls());
  case Truncated cut -> System.out.println("It ran out of room: " + cut.text());
  case Refusal refusal -> System.out.println("It will not say: " + refusal.reason());
  case Failure failure -> System.out.println(failure.kind() + ": " + failure.reason());
}
```

Every kind of result is nested in `InferenceResult`, so `org.jwcarman.varve.Answer` does not exist.

Each has a `usage()`: the model, and the tokens that were read, written, cached and spent on
reasoning. A count the vendor did not give is empty, which is not the same as zero.

## Keep a conversation going

Varve remembers nothing between calls. Keep the turns yourself, end each one the way it went, and show the model
the earlier ones with `withHistory`:

```java
import java.util.ArrayList;
import java.util.List;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.InferenceProvider;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result.Answered;
import org.jwcarman.varve.Turn.Result.Failed;
import org.jwcarman.varve.Turn.Result.Refused;

class Chat {

  private final InferenceProvider provider;
  private final InferenceOptions options;
  private final List<Turn> turns = new ArrayList<>();

  Chat(InferenceProvider provider, InferenceOptions options) {
    this.provider = provider;
    this.options = options;
  }

  InferenceResult say(String input) {
    var context = InferenceContext.of("Answer in one sentence.", input).withHistory(turns);
    var result = provider.infer(context, options);
    turns.add(context.activeTurn().ended(how(result)));
    return result;
  }

  private static Turn.Result how(InferenceResult result) {
    return switch (result) {
      case Answer answer -> new Answered(answer.content());
      case Truncated cut -> new Answered(cut.content());
      case Refusal _ -> new Refused();
      case ToolCalls _, Failure _ -> new Failed();
    };
  }
}
```

This one offers no tools. With tools, answer the calls first, as below, and end the turn of the last context, which
has the calls in it. [The Context](context.md#when-a-turn-is-over) says more about ending a turn, and
[Saving a Conversation](saving.md) how to keep the turns in a file or a database.

## Show it a picture or a document

`Media` is a picture or a document. Put it in the turn beside the words:

```java
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.Turn;

var question = "What did this cost?";
var receipt = Media.of("image/png", Files.readAllBytes(Path.of("receipt.png"))).named("receipt");

var context =
    InferenceContext.of("Read receipts.", question)
        .withActiveTurn(Turn.of(List.of(new Text(question), receipt)));
```

| Vendor | Pictures | Documents |
|---|---|---|
| OpenAI | any `image/` type | PDF |
| Anthropic | PNG, JPEG, GIF, WebP | PDF, plain text |
| Gemini | PNG, JPEG, WebP | PDF, plain text, CSV, Word, Excel, PowerPoint, OpenDocument |
| Bedrock | PNG, JPEG, GIF, WebP | PDF, plain text, CSV, HTML, Markdown, Word, Excel |

The model itself has to be one that can see. Instead of a type that is not in the table, or a file too large for
Anthropic, Gemini or Bedrock, the model is sent a note that it cannot be shown. There is no error.

## Give it a tool

Add `varve-tool`, which has the same version as the others:

```xml
<dependency>
  <groupId>org.jwcarman.varve</groupId>
  <artifactId>varve-tool</artifactId>
  <version>0.1.0</version>
</dependency>
```

A `Tool` has a descriptor, which is what the model is told, and does what a call asks. The descriptor is a
name, a description and a JSON Schema for the arguments:

```java
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;

class WeatherTool implements Tool {

  @Override
  public ToolDescriptor descriptor() {
    return new ToolDescriptor(
        "get_weather",
        "Says what the weather is like in a city now.",
        new Schema(
            """
            {"type": "object",
             "properties": {"city": {"type": "string"}},
             "required": ["city"],
             "additionalProperties": false}
            """));
  }

  @Override
  public ToolResult call(ToolCall call) {
    return ToolResult.of(call, weatherFor(call.arguments()));
  }
}
```

`weatherFor` is yours. What it gets is JSON that nothing has checked against the schema.

Put your tools in a `Toolbox`. It says what to show the model, and has the right tool answer each call:

```java
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.tool.Toolbox;

var tools = Toolbox.of(new WeatherTool());

var context =
    InferenceContext.of("Help people decide what to wear.", "Do I need a coat in Cincinnati?")
        .withTools(tools.descriptors());

var result = provider.infer(context, options);
while (result instanceof ToolCalls wanted) {
  var results = wanted.calls().stream().map(tools::call).toList();
  context = context.with(wanted.with(results));
  result = provider.infer(context, options);
}
```

Every call needs one result. When a tool cannot do what was asked, or the arguments make no sense, return
`ToolResult.failed(call, reason)` so that the model knows. A `Toolbox` does that for a name the model made
up.

Throw only when something broke, such as a lost connection. A `Toolbox` lets that through, because it may
be that nobody knows if the thing was done, and the model should not be told that it was not.

A real loop needs a limit. On the last round, use
`options.withToolChoice(ToolChoice.ANSWER)` to ask for an answer without another call.

Tools that belong together can come from one `ToolSource`, and a `Toolbox` takes any mix of tools and
sources:

```java
ToolSource office = () -> List.of(new CalendarTool(), new MailTool());

var tools = Toolbox.of(new WeatherTool(), office);
```

It asks each source once, when it is made. If a source's tools change, make a new `Toolbox` before the next
turn, because the tools should stay the same during one.

### Tools of annotated methods

`varve-tool-annotation` makes the descriptor and reads the arguments for you:

```java
// Needs varve-tool-annotation, in the same version as varve-core.
import io.swagger.v3.oas.annotations.media.Schema;
import org.jwcarman.varve.tool.Toolbox;
import org.jwcarman.varve.tool.annotation.AnnotatedTools;
import org.jwcarman.varve.tool.annotation.ToolMethod;

class Office {

  @ToolMethod("Reads a document from the shared drive.")
  String read(@Schema(description = "Where it is, such as /plans/2027.pdf") String path) {
    return textOf(path);
  }
}

var tools = Toolbox.of(AnnotatedTools.of(new Office()));
```

`@Schema` is Swagger's, `io.swagger.v3.oas.annotations.media.Schema`, and not Varve's own `Schema`. Compile with
`-parameters`, so that the parameters keep their names.

Describe every parameter, an `Optional` one too. Without a description, `AnnotatedTools.of` throws. The model has to
fill in every parameter that is not an `Optional` or a `@Nullable`.

The same goes for the fields of an object that the model fills in. In `record Order(int count, String sku,
Optional<String> note)`, only `note` may be left out. A field that has a value of its own, such as
`int count = 5` in a class, has to be there as well: make it an `Optional` or a `@Nullable Integer` if the
model may leave it out.

Text goes back as it is, pictures and documents too, and anything else as JSON. When an argument is missing or
does not fit the schema, the model is told what is wrong and the method is not called.

That goes for the limits you set too. Use the annotations of Jakarta Validation,
`jakarta.validation.constraints`:

```java
@ToolMethod("Books a table.")
String book(@Schema(description = "How many people.") @Min(1) @Max(12) int people) {
  return reserve(people);
}
```

The model is told the limits, and Varve checks them itself, so you need no validator such as Hibernate
Validator. It checks only what the model fills in, not what a `ParameterResolver` gives or what the method
returns.

A constraint that a JSON schema has no way to say, such as `@Past` or one with a validator of your own, is an
error when the tools are made, because nothing would check it. Check that inside the method instead.
Methodical's guide lists
[the ones that work](https://jwcarman.org/methodical/guides/json-schema/#annotations). `@Schema` can set
limits as well, such as `minimum = "1"`.

The descriptor says what shape a result has if it always goes back as JSON, as a record or a list of them does.
For now only OpenAI's Responses API has a place for that. For a tool you write yourself, add it with
`ToolDescriptor.withOutput`. The tools of an MCP server have the one that the server gives.

A method that takes the `ToolCall` can return `ToolResult.failed(call, reason)` when it cannot do something.
What it throws is thrown.

A parameter that the model must not see comes from a
[Methodical](https://jwcarman.org/methodical/) `ParameterResolver`:

```java
ParameterResolver<ToolCall> keys =
    info -> info.hasAnnotation(IdempotencyKey.class) ? Optional.of(call -> KEY.get()) : Optional.empty();

var payments = AnnotatedTools.of(new Payments(), config -> config.resolver(keys));
```

`IdempotencyKey` is an annotation of yours, and `KEY` a `ScopedValue` that you set around the call. It has to be
set on the thread that makes the call.

### Tools of an MCP server

`varve-tool-mcp` makes a `ToolSource` of an MCP server. You build the client with the
[MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk), and hand it over to `McpToolSource.of`, from
`org.jwcarman.varve.tool.mcp`.

The SDK has two clients, with no interface in common, and neither speaks every version of the protocol. Pick
the one for your server:

| The server speaks | The client |
|---|---|
| 2025-11-25 or earlier | `io.modelcontextprotocol.client.McpSyncClient` |
| 2026-07-28 | `io.modelcontextprotocol.modern.client.McpSyncClient` |

A server that speaks only 2026-07-28 refuses the first one, with an error such as
`Mcp-Method header is missing`.

#### A server that speaks 2025-11-25 or earlier

`McpClient`, `HttpClientStreamableHttpTransport`, `ServerParameters` and `StdioClientTransport` come from
`io.modelcontextprotocol.client` and its `transport` package. Over HTTP:

```java
var transport = HttpClientStreamableHttpTransport.builder("http://localhost:8080").endpoint("/mcp").build();
var client = McpClient.sync(transport).requestTimeout(Duration.ofMinutes(2)).build();

var tools = Toolbox.of(new WeatherTool(), McpToolSource.of(client));
```

For a server that is a program of its own, talking over its input and output:

```java
var server = ServerParameters.builder("my-server").args("--stdio").build();
var client = McpClient.sync(new StdioClientTransport(server, McpJsonDefaults.getMapper())).build();
```

Close the client when you no longer need its tools.

#### A server that speaks 2026-07-28

Here `McpClient` and the transports come from `io.modelcontextprotocol.modern.client` and its `transport`
package. The SDK says that this API may still change in minor releases until its 3.0, so a new version of the
SDK may need a new version of Varve. Over HTTP:

```java
var transport = HttpClientMcpTransport.builder("http://localhost:8080/mcp").build();
var client = McpClient.sync(transport).roundTimeout(Duration.ofMinutes(2)).build();

var tools = Toolbox.of(McpToolSource.of(client));
```

For a program of its own, `ServerParameters` comes from `io.modelcontextprotocol.client.transport` as above:

```java
var server = ServerParameters.builder("my-server").build();
var transport = StdioMcpClientTransport.builder(server).start();
var client = McpClient.sync(transport).build();
```

This client has nothing to close. Close the stdio transport, which stops the program.

A tool may ask the user something while it runs. Give the client's builder a handler to answer it, such as
`formElicitation`. Without one the call gives a failed result, which says that the tool did not finish.

#### What a call gives

How the client connects, how it signs in and how long it waits are its settings. Both clients give up on a
request after 20 seconds unless you say otherwise.

The model is told when the server says that a call failed or was not valid. A lost connection, a call that
took too long and any other error are thrown, because the work may have been done.

Two servers may have tools with the same name. A `Toolbox` does not take both.

### Only some of the tools

A server often has more tools than a model needs. `only` keeps the ones you name, and works on any source of
tools:

```java
var tools = Toolbox.of(McpToolSource.of(client).only("search_issues", "get_issue"));
```

If the source has no tool of some name, `Toolbox.of` throws. `filtered` keeps whatever a condition says, and does
not mind when that is nothing:

```java
var tools = Toolbox.of(McpToolSource.of(client).filtered(tool -> tool.name().startsWith("get_")));
```

The model does not see the others, and a `Toolbox` does not call them.

### Without a `Toolbox`

You can do without `varve-tool`. `withTools` takes any descriptors, and a `ToolResult` can come from
anywhere.

## Ask for an answer in a shape

Give the shape as a JSON Schema. The answer's `text()` is then JSON:

```java
import org.jwcarman.varve.InferenceOptions;
import org.jwcarman.varve.Schema;

var options =
    InferenceOptions.of(model)
        .withAnswerSchema(
            new Schema(
                """
                {"type": "object",
                 "properties": {"sku": {"type": "string"}, "count": {"type": "integer"}},
                 "required": ["sku", "count"],
                 "additionalProperties": false}
                """));
```

Check it before you trust it, because not every server enforces a shape.

### Turn the answer into a Java record

Varve does not make a schema of a Java class, or an object of an answer. Write the schema yourself, as above, and
read the text with Jackson or whatever JSON library you have:

```java
import org.jwcarman.varve.InferenceResult.Answer;
import tools.jackson.databind.json.JsonMapper;

record Order(String sku, int count) {}

if (provider.infer(context, options) instanceof Answer answer) {
  var order = JsonMapper.shared().readValue(answer.text(), Order.class);
}
```

Jackson throws if the text is not JSON. It does not check the rest of the schema.

## Hear it as it is written

Pass a narrator, and it hears the words as they arrive. The whole result is still returned at the end.

```java
var result = provider.infer(context, options, System.out::print);
```

## Call it without waiting

`infer` blocks until the result is there. There is no asynchronous version, and none that gives a
`CompletableFuture` or a `Flux`. Call it from a virtual thread instead:

```java
import java.util.concurrent.Executors;

try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
  var first = threads.submit(() -> provider.infer(one, options));
  var second = threads.submit(() -> provider.infer(two, options));

  System.out.println(first.get());
  System.out.println(second.get());
}
```
