/*
 * Copyright © 2026 James Carman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jwcarman.varve.tool.annotation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.Serializable;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.attribute.MethodParametersAttribute;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.methodical.MethodInvocationException;
import org.jwcarman.methodical.Named;
import org.jwcarman.methodical.ParameterResolutionException;
import org.jwcarman.methodical.ParameterResolutionException.Reason;
import org.jwcarman.methodical.ParameterResolver;
import org.jwcarman.methodical.schema.validation.SchemaViolation;
import org.jwcarman.methodical.schema.validation.SchemaViolationException;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.ToolDescriptor;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.tool.Tool;
import org.jwcarman.varve.tool.Toolbox;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

@DisplayNameGeneration(ReplaceUnderscores.class)
class AnnotatedToolsTest {

  private static final JsonMapper MAPPER = JsonMapper.shared();

  private static ToolCall call(String tool, String arguments) {
    return new ToolCall("1", tool, arguments);
  }

  private static ToolResult result(Object target, String tool, String arguments) {
    return Toolbox.of(AnnotatedTools.of(target)).call(call(tool, arguments));
  }

  private static ToolResult said(String text) {
    return new ToolResult("1", List.of(new Text(text)), false);
  }

  private static ToolResult failed(String reason) {
    return new ToolResult("1", List.of(new Text(reason)), true);
  }

  private static String reason(ToolResult result) {
    assertThat(result.failed()).isTrue();
    return ((Text) result.content().getFirst()).text();
  }

  private static JsonNode schema(Tool tool) {
    return MAPPER.readTree(tool.descriptor().arguments().json());
  }

  private static JsonNode schema(Object target) {
    return schema(AnnotatedTools.of(target).tools().getFirst());
  }

  private static List<String> names(Object target) {
    return AnnotatedTools.of(target).tools().stream()
        .map(Tool::descriptor)
        .map(ToolDescriptor::name)
        .toList();
  }

  enum Fit {
    SMALL,
    LARGE
  }

  record Item(
      @Schema(description = "What it is.") String title, @JsonProperty("how_many") int count) {}

  @Target(ElementType.PARAMETER)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Key {}

  @Nested
  class Finding_methods {

    static class Office {

      protected int written;

      @ToolMethod("Writes.")
      void write() {
        written++;
      }

      @ToolMethod("Reads.")
      private String read() {
        return "read";
      }

      @ToolMethod(value = "Counts.", name = "count_pages")
      public int count() {
        return 3;
      }

      @ToolMethod("Adds nothing.")
      static String nothing() {
        return "nothing";
      }

      String notATool() {
        return "";
      }
    }

    @Test
    void finds_every_annotated_method_in_the_order_of_their_names() {
      assertThat(names(new Office())).containsExactly("count_pages", "nothing", "read", "write");
    }

    @Test
    void tells_the_model_what_the_annotation_says() {
      assertThat(AnnotatedTools.of(new Office()).tools().getFirst().descriptor().description())
          .isEqualTo("Counts.");
    }

    @Test
    void calls_a_method_that_returns_nothing() {
      var office = new Office();
      assertThat(result(office, "write", "{}")).isEqualTo(new ToolResult("1", List.of(), false));
      assertThat(office.written).isEqualTo(1);
    }

    @Test
    void calls_whatever_the_method_is() {
      assertThat(result(new Office(), "read", "{}")).isEqualTo(said("read"));
      assertThat(result(new Office(), "nothing", "{}")).isEqualTo(said("nothing"));
      assertThat(result(new Office(), "count_pages", "{}")).isEqualTo(said("3"));
    }

    static class Branch extends Office {

      /** As a proxy's class does it, without the annotation. */
      @Override
      public int count() {
        return 4;
      }

      @Override
      @ToolMethod("Writes better.")
      void write() {
        written += 2;
      }
    }

    @Test
    void finds_what_is_inherited_and_calls_what_overrides_it() {
      assertThat(names(new Branch())).containsExactly("count_pages", "nothing", "read", "write");
      assertThat(result(new Branch(), "count_pages", "{}")).isEqualTo(said("4"));
      assertThat(AnnotatedTools.of(new Branch()).tools().getLast().descriptor().description())
          .isEqualTo("Writes better.");
    }

    abstract static class Shelf<T> {

      @ToolMethod("Puts something on it.")
      String put(@Schema(description = "What to put there.") T thing) {
        return "put " + thing;
      }
    }

    static class ItemShelf extends Shelf<Item> {}

    @Test
    void knows_what_a_type_variable_stands_for() {
      assertThat(schema(new ItemShelf()).toString()).contains("how_many");
      assertThat(result(new ItemShelf(), "put", "{\"thing\":{\"title\":\"a\",\"how_many\":2}}"))
          .isEqualTo(said("put Item[title=a, count=2]"));
    }

    static class LoudShelf extends Shelf<Item> {

      @Override
      @ToolMethod("Puts something on it, loudly.")
      String put(@Schema(description = "What to put there.") Item thing) {
        return "PUT " + thing.title();
      }
    }

    @Test
    void counts_an_overridden_method_once_even_if_its_types_differ() {
      var tools = AnnotatedTools.of(new LoudShelf()).tools();
      assertThat(tools).hasSize(1);
      assertThat(tools.getFirst().descriptor().description()).endsWith("loudly.");
      assertThat(result(new LoudShelf(), "put", "{\"thing\":{\"title\":\"a\",\"how_many\":2}}"))
          .isEqualTo(said("PUT a"));
    }

    static class Hidden {

      @ToolMethod("Peeks.")
      public String peek() {
        return "peeked";
      }

      @ToolMethod("Finds by number.")
      public String find(@Schema(description = "Which.") Integer number) {
        return "number " + number;
      }
    }

    /** Java gives a public class a method of its own to reach the hidden one. */
    public static class Open extends Hidden {

      @ToolMethod("Looks.")
      public String look() {
        return "looked";
      }

      @ToolMethod(value = "Peeks somewhere.", name = "peek_at")
      public String peek(@Schema(description = "Where.") String where) {
        return "peeked at " + where;
      }

      @ToolMethod(value = "Finds by name.", name = "find_name")
      public String find(@Schema(description = "Who.") String name) {
        return "name " + name;
      }
    }

    @Test
    void finds_what_a_public_class_inherits_from_a_hidden_one() {
      assertThat(names(new Open())).containsExactly("find", "find_name", "look", "peek", "peek_at");
      assertThat(result(new Open(), "find", "{\"number\":3}")).isEqualTo(said("number 3"));
      assertThat(result(new Open(), "peek", "{}")).isEqualTo(said("peeked"));
    }

    static class Lender {

      @ToolMethod("Lends.")
      Object lend() {
        return 1;
      }
    }

    static class BookLender extends Lender {

      @Override
      @ToolMethod("Lends a book.")
      String lend() {
        return "book";
      }
    }

    @Test
    void counts_an_overridden_method_once_even_if_its_result_differs() {
      var tools = AnnotatedTools.of(new BookLender()).tools();
      assertThat(tools).hasSize(1);
      assertThat(tools.getFirst().descriptor().description()).isEqualTo("Lends a book.");
    }

    @Test
    void needs_at_least_one() {
      var none = new Object();
      assertThatThrownBy(() -> AnnotatedTools.of(none))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("java.lang.Object");
    }

    static class Twice {

      @ToolMethod("One.")
      String go() {
        return "";
      }

      @ToolMethod("Another.")
      String go(@Schema(description = "Where.") String where) {
        return where;
      }
    }

    @Test
    void leaves_two_of_one_name_to_the_toolbox() {
      var source = AnnotatedTools.of(new Twice());
      assertThatThrownBy(() -> Toolbox.of(source))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("go");
    }
  }

  @Nested
  class Describing_arguments {

    static class Everything {

      @ToolMethod("Takes everything.")
      String take(
          @Schema(description = "A text.") String text,
          @Schema(description = "A number.", minimum = "1") int number,
          @Parameter(description = "A size.") Fit size,
          @Schema(description = "Some items.") List<Item> items,
          @Schema(description = "One item.") Item item,
          @Schema(description = "A day, if any.") Optional<LocalDate> day,
          @Schema(description = "A limit, if any.") OptionalInt limit,
          @Named("other_name") @Schema(description = "Named otherwise.") boolean named) {
        return String.join(
            "|",
            text,
            "" + number,
            "" + size,
            "" + items,
            "" + item,
            "" + day,
            "" + limit,
            "" + named);
      }
    }

    private final JsonNode schema = schema(new Everything());

    @Test
    void names_each_argument() {
      assertThat(schema.path("type").asString()).isEqualTo("object");
      assertThat(schema.path("properties").propertyNames())
          .containsExactly("text", "number", "size", "items", "item", "day", "limit", "other_name");
    }

    @Test
    void requires_all_but_the_optional_ones() {
      assertThat(schema.path("required").valueStream().map(JsonNode::asString))
          .containsExactly("text", "number", "size", "items", "item", "other_name");
    }

    @ParameterizedTest
    @CsvSource({
      "text, A text.",
      "number, A number.",
      "size, A size.",
      "items, Some items.",
      "item, One item.",
      "day, 'A day, if any.'",
      "limit, 'A limit, if any.'",
      "other_name, Named otherwise."
    })
    void describes_each_argument(String name, String description) {
      assertThat(schema.path("properties").path(name).path("description").asString())
          .isEqualTo(description);
    }

    @Test
    void says_what_may_be_in_them() {
      var properties = schema.path("properties");
      assertThat(properties.path("number").path("minimum").asInt()).isEqualTo(1);
      assertThat(properties.path("size").toString()).contains("SMALL", "LARGE");
      assertThat(schema.toString()).contains("how_many", "What it is.");
    }

    @Test
    void gets_what_it_described() {
      var arguments =
          """
          {"text": "t", "number": 7, "size": "LARGE",
           "items": [{"title": "a", "how_many": 1}], "item": {"title": "b", "how_many": 2},
           "day": "2027-01-01", "limit": 5, "other_name": true}
          """;
      assertThat(result(new Everything(), "take", arguments))
          .isEqualTo(
              said(
                  "t|7|LARGE|[Item[title=a, count=1]]|Item[title=b, count=2]"
                      + "|Optional[2027-01-01]|OptionalInt[5]|true"));
    }

    @Test
    void does_without_the_optional_ones() {
      var arguments =
          """
          {"text": "", "number": 7, "size": "SMALL", "items": [],
           "item": {"title": "b", "how_many": 2}, "day": null, "other_name": false, "extra": 1}
          """;
      assertThat(result(new Everything(), "take", arguments))
          .isEqualTo(
              said("|7|SMALL|[]|Item[title=b, count=2]|Optional.empty|OptionalInt.empty|false"));
    }

    static class NoArguments {

      @ToolMethod("Takes nothing.")
      String go() {
        return "gone";
      }
    }

    @Test
    void may_have_none() {
      var none = schema(new NoArguments());
      assertThat(none.path("type").asString()).isEqualTo("object");
      assertThat(none.path("properties").isEmpty()).isTrue();
      assertThat(none.has("required")).isFalse();
    }

    static class Snaky {

      @ToolMethod("Takes an address.")
      Address go(@Schema(description = "Where.") Address address) {
        return address;
      }
    }

    record Address(String zipCode) {}

    @Test
    void agrees_with_the_mapper_it_was_given() {
      var mapper =
          JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
      var tool = AnnotatedTools.of(new Snaky(), config -> config.mapper(mapper)).tools().getFirst();
      assertThat(schema(tool).toString()).contains("zip_code").doesNotContain("zipCode");
      var arguments = "{\"address\":{\"zip_code\":\"45202\"}}";
      assertThat(tool.call(call("go", arguments))).isEqualTo(said("{\"zip_code\":\"45202\"}"));
    }
  }

  @Nested
  class Refusing_what_cannot_be_a_tool {

    private static void refused(Object target, String... because) {
      assertThatThrownBy(() -> AnnotatedTools.of(target))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContainingAll(because);
    }

    static class Undescribed {

      @ToolMethod(" ")
      String go() {
        return "";
      }
    }

    static class UndescribedArgument {

      @ToolMethod("Goes.")
      String go(@Schema(description = "Where.") String where, String when) {
        return where + when;
      }
    }

    static class BlankArgument {

      @ToolMethod("Goes.")
      String go(@Schema(description = " ") String where) {
        return where;
      }
    }

    static class Promise {

      @ToolMethod("Goes.")
      CompletableFuture<String> go() {
        return CompletableFuture.completedFuture("");
      }
    }

    static class OldPromise {

      @ToolMethod("Goes.")
      Future<String> go() {
        return CompletableFuture.completedFuture("");
      }
    }

    static class Stage {

      @ToolMethod("Goes.")
      CompletionStage<String> go() {
        return CompletableFuture.completedFuture("");
      }
    }

    /** The same class, compiled as if without {@code -parameters}. */
    private static Object withoutParameterNames(Class<?> type) throws Exception {
      byte[] bytes;
      try (var in = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
        bytes = in.readAllBytes();
      }
      var format = ClassFile.of();
      var stripped =
          format.transformClass(
              format.parse(bytes),
              ClassTransform.transformingMethods((method, element) -> {
                if (!(element instanceof MethodParametersAttribute)) {
                  method.with(element);
                }
              }));
      var loader =
          new ClassLoader(type.getClassLoader()) {
            Class<?> define() {
              return defineClass(type.getName(), stripped, 0, stripped.length);
            }
          };
      var constructor = loader.define().getDeclaredConstructor();
      constructor.setAccessible(true);
      return constructor.newInstance();
    }

    @Test
    void such_as_one_whose_arguments_lost_their_names() throws Exception {
      refused(withoutParameterNames(Nameless.class), "Nameless.go", "-parameters");
    }

    @Test
    void but_not_one_whose_arguments_are_named_some_other_way() throws Exception {
      assertThat(result(withoutParameterNames(NamedAnyway.class), "go", "{\"where\":\"there\"}"))
          .isEqualTo(said("there"));
    }

    @Test
    void such_as_one_without_a_description() {
      refused(new Undescribed(), "Undescribed.go", "no description");
    }

    @Test
    void such_as_one_with_an_argument_without_a_description() {
      refused(new UndescribedArgument(), "UndescribedArgument.go", "when", "@Schema", "resolver");
      refused(new BlankArgument(), "BlankArgument.go", "where");
    }

    @Test
    void such_as_one_that_does_not_wait_for_its_result() {
      refused(new Promise(), "Promise.go", "wait");
      refused(new OldPromise(), "OldPromise.go", "wait");
      refused(new Stage(), "Stage.go", "wait");
    }
  }

  @Nested
  class Bad_arguments {

    static class Shop {

      private int sales;

      @ToolMethod("Sells.")
      String sell(
          @Schema(description = "What.") String item,
          @Schema(description = "How many.") Integer count,
          @Schema(description = "Which size.") Optional<Fit> size) {
        sales++;
        return item + count + size;
      }
    }

    private final Shop shop = new Shop();

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "{", "null", "[1]", "3", "\"text\""})
    void have_to_be_an_object(String arguments) {
      assertThat(result(shop, "sell", arguments))
          .isEqualTo(failed("The arguments are not a JSON object."));
      assertThat(shop.sales).isZero();
    }

    @Test
    void are_explained_to_the_model() {
      assertThat(reason(result(shop, "sell", "{\"item\":\"hat\",\"count\":\"many\"}")))
          .isEqualTo("The arguments do not fit:\n/count: string found, integer expected");
    }

    static class Timer {

      @ToolMethod("Waits.")
      String wait(
          @Schema(description = "How many.") int count,
          @Schema(description = "Until when.") LocalDateTime time) {
        return count + "x" + time;
      }
    }

    @ParameterizedTest
    @CsvSource(
        quoteCharacter = '`',
        value = {
          "99999999999, 2027-01-01T10:00:00, The argument count cannot be used: Numeric value",
          "1, soon, The argument time cannot be used: Cannot deserialize value",
          "1, ``, Argument 'time' requires a value"
        })
    void may_fit_the_schema_and_still_be_no_use(String count, String time, String reason) {
      var arguments = "{\"count\":%s,\"time\":\"%s\"}".formatted(count, time);
      assertThat(reason(result(new Timer(), "wait", arguments))).startsWith(reason);
    }

    @Test
    void are_missing_all_at_once() {
      assertThat(result(shop, "sell", "{}")).isEqualTo(failed("Missing: item, count."));
      assertThat(result(shop, "sell", "{\"item\":\"hat\",\"count\":null}"))
          .isEqualTo(failed("Missing: count."));
      assertThat(shop.sales).isZero();
    }

    @ParameterizedTest
    @CsvSource(
        quoteCharacter = '`',
        value = {
          "count, `{\"item\":\"hat\",\"count\":\"many\"}`",
          "count, `{\"item\":\"hat\",\"count\":\"\"}`",
          "count, `{\"item\":\"hat\",\"count\":99999999999}`",
          "count, `{\"item\":\"hat\",\"count\":[1]}`",
          "item, `{\"item\":{\"a\":1},\"count\":1}`",
          "size, `{\"item\":\"hat\",\"count\":1,\"size\":\"HUGE\"}`"
        })
    void are_named_when_they_do_not_fit(String argument, String arguments) {
      assertThat(reason(result(shop, "sell", arguments)))
          .contains(argument)
          .doesNotContain("Source:", "reference chain");
      assertThat(shop.sales).isZero();
    }
  }

  @Nested
  class Fields_of_an_object {

    record Line(
        String item,
        int count,
        Optional<String> note,
        OptionalInt discount,
        @Nullable String gift) {}

    static class Parcel {

      public int weight = 5;
      @Nullable public Integer height;
    }

    static class Store {

      private int orders;

      @ToolMethod("Orders one thing.")
      String one(@Schema(description = "What to order.") Line line) {
        orders++;
        return line.toString();
      }

      @ToolMethod("Orders many things.")
      String many(@Schema(description = "What to order.") List<Line> lines) {
        orders++;
        return lines.toString();
      }

      @ToolMethod("Sends a parcel.")
      String send(@Schema(description = "What to send.") Parcel parcel) {
        orders++;
        return parcel.weight + "|" + parcel.height;
      }
    }

    private final Store store = new Store();

    private JsonNode argument(String tool, String name) {
      return AnnotatedTools.of(store).tools().stream()
          .filter(it -> it.descriptor().name().equals(tool))
          .map(AnnotatedToolsTest::schema)
          .map(it -> it.path("properties").path(name))
          .findFirst()
          .orElseThrow();
    }

    private static List<String> required(JsonNode schema) {
      return schema.path("required").valueStream().map(JsonNode::asString).toList();
    }

    @Test
    void are_required_unless_they_are_optional() {
      assertThat(required(argument("one", "line"))).containsExactlyInAnyOrder("item", "count");
      assertThat(required(argument("many", "lines").path("items")))
          .containsExactlyInAnyOrder("item", "count");
    }

    @Test
    void are_required_even_if_they_have_a_value_of_their_own() {
      assertThat(required(argument("send", "parcel"))).containsExactly("weight");
      assertThat(reason(result(store, "send", "{\"parcel\":{}}")))
          .startsWith("The arguments do not fit:\n/parcel/weight: ");
      assertThat(store.orders).isZero();
    }

    @Test
    void may_be_left_out_if_they_are_optional() {
      assertThat(result(store, "one", "{\"line\":{\"item\":\"hat\",\"count\":2}}"))
          .isEqualTo(
              said(
                  "Line[item=hat, count=2, note=Optional.empty, discount=OptionalInt.empty,"
                      + " gift=null]"));
      assertThat(result(store, "send", "{\"parcel\":{\"weight\":7}}")).isEqualTo(said("7|null"));
    }

    @ParameterizedTest
    @CsvSource(
        quoteCharacter = '`',
        value = {
          "one, /line/count, `{\"line\":{\"item\":\"hat\"}}`",
          "one, /line/item, `{\"line\":{\"count\":2}}`",
          "many, /lines/1/count, `{\"lines\":[{\"item\":\"hat\",\"count\":2},{\"item\":\"cap\"}]}`"
        })
    void are_named_when_they_are_missing(String tool, String where, String arguments) {
      assertThat(reason(result(store, tool, arguments)))
          .startsWith("The arguments do not fit:\n" + where + ": ")
          .hasLineCount(2);
      assertThat(store.orders).isZero();
    }
  }

  @Nested
  class The_shape_of_the_result {

    record Room(String name, int beds, @Nullable String view) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Sparse(int count, List<String> names) {}

    static class Shaped {

      @ToolMethod("Gives a room.")
      Room room() {
        return new Room("B12", 2, null);
      }

      @ToolMethod("Gives a room, if there is one.")
      Optional<Room> maybe() {
        return Optional.of(room());
      }

      @ToolMethod("Gives rooms.")
      List<Room> rooms() {
        return List.of(room());
      }

      @ToolMethod("Gives names, if there are any.")
      Sparse sparse() {
        return new Sparse(0, List.of());
      }

      @ToolMethod("Gives names.")
      List<String> words() {
        return List.of("B12");
      }

      @ToolMethod("Gives a number.")
      int number() {
        return 2;
      }
    }

    static class Shapeless {

      @ToolMethod("Gives nothing.")
      void nothing() {
        // There is nothing to give.
      }

      @ToolMethod("Gives text.")
      String text() {
        return "text";
      }

      @ToolMethod("Gives text, if there is any.")
      Optional<String> maybeText() {
        return Optional.of("text");
      }

      @ToolMethod("Gives text of some kind.")
      StringBuilder builder() {
        return new StringBuilder("text");
      }

      @ToolMethod("Gives a result.")
      ToolResult result(ToolCall call) {
        return ToolResult.of(call, "text");
      }

      @ToolMethod("Gives a picture.")
      Media picture() {
        return new Media("image/png", "AAEC", Optional.empty());
      }

      @ToolMethod("Gives pictures.")
      List<Media> pictures() {
        return List.of(picture());
      }

      @ToolMethod("Gives content.")
      List<ToolResultContent> content() {
        return List.of(picture());
      }

      @ToolMethod("Gives who knows what, several times.")
      List<?> several() {
        return List.of(picture());
      }

      @ToolMethod("Gives who knows what.")
      Object anything() {
        return "text";
      }

      @ToolMethod("Gives something that text is too.")
      Serializable serializable() {
        return "text";
      }

      @ToolMethod("Gives any JSON.")
      JsonNode json() {
        return MAPPER.createObjectNode();
      }
    }

    private static Tool tool(Object target, String name) {
      return AnnotatedTools.of(target).tools().stream()
          .filter(it -> it.descriptor().name().equals(name))
          .findFirst()
          .orElseThrow();
    }

    private static JsonNode output(String name) {
      return MAPPER.readTree(tool(new Shaped(), name).descriptor().output().orElseThrow().json());
    }

    private static final String ROOM =
        """
        {"type":"object","properties":{"beds":{"type":"integer"},"name":{"type":"string"},\
        "view":{"type":["string","null"]}},"required":["beds","name"]}\
        """;

    @ParameterizedTest
    @ValueSource(strings = {"room", "maybe"})
    void is_told_for_an_object(String name) {
      assertThat(output(name)).isEqualTo(MAPPER.readTree(ROOM));
    }

    @Test
    void does_not_promise_what_may_be_left_out() {
      assertThat(output("sparse").path("properties").propertyNames())
          .containsExactlyInAnyOrder("count", "names");
      assertThat(output("sparse").path("required").valueStream().map(JsonNode::asString))
          .containsExactly("count");
      assertThat(result(new Shaped(), "sparse", "{}")).isEqualTo(said("{\"count\":0}"));
    }

    @Test
    void is_told_for_what_else_goes_back_as_json() {
      assertThat(output("rooms"))
          .isEqualTo(MAPPER.readTree("{\"type\":\"array\",\"items\":" + ROOM + "}"));
      assertThat(output("words"))
          .isEqualTo(MAPPER.readTree("{\"type\":\"array\",\"items\":{\"type\":\"string\"}}"));
      assertThat(output("number")).isEqualTo(MAPPER.readTree("{\"type\":\"integer\"}"));
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "nothing",
          "text",
          "maybeText",
          "builder",
          "result",
          "picture",
          "pictures",
          "content",
          "several",
          "anything",
          "serializable",
          "json"
        })
    void is_not_told_if_it_may_be_something_else(String name) {
      assertThat(tool(new Shapeless(), name).descriptor().output()).isEmpty();
    }
  }

  @Nested
  class Limits_in_the_schema {

    record Guest(@Schema(description = "Who.", minLength = 2) String name) {}

    static class Hotel {

      private int bookings;

      @ToolMethod("Books a room.")
      String book(
          @Schema(description = "How many nights.", minimum = "1", maximum = "30") int nights,
          @Schema(description = "Which room.", pattern = "[A-Z][0-9]+") String room,
          @Schema(description = "From when, if known.") Optional<LocalDate> from,
          @Schema(description = "Who comes.") List<Guest> guests) {
        bookings++;
        return nights + room + from + guests.size();
      }
    }

    private final Hotel hotel = new Hotel();

    private ToolResult book(String nights, String room, String from, String guests) {
      return result(
          hotel,
          "book",
          "{\"nights\":%s,\"room\":\"%s\",\"from\":%s,\"guests\":%s}"
              .formatted(nights, room, from, guests));
    }

    @Test
    void let_through_what_fits() {
      assertThat(book("1", "B12", "\"2027-01-01\"", "[{\"name\":\"Al\"}]"))
          .isEqualTo(said("1B12Optional[2027-01-01]1"));
      assertThat(book("30", "C1", "null", "[]")).isEqualTo(said("30C1Optional.empty0"));
    }

    @ParameterizedTest
    @CsvSource(
        quoteCharacter = '`',
        value = {
          "/nights, 0, A1, null, []",
          "/nights, 31, A1, null, []",
          "/nights, 1.5, A1, null, []",
          "/nights, `\"2\"`, A1, null, []",
          "/room, 1, a1, null, []",
          "/from, 1, A1, `\"tomorrow\"`, []",
          "/guests/1/name, 1, A1, null, `[{\"name\":\"Al\"},{\"name\":\"B\"}]`"
        })
    void keep_out_what_does_not(
        String where, String nights, String room, String from, String guests) {
      assertThat(reason(book(nights, room, from, guests)))
          .startsWith("The arguments do not fit:\n" + where + ": ");
      assertThat(hotel.bookings).isZero();
    }

    @Test
    void are_all_reported_at_once() {
      assertThat(reason(book("0", "a1", "null", "[]")).lines())
          .hasSize(3)
          .anyMatch(line -> line.startsWith("/nights: "))
          .anyMatch(line -> line.startsWith("/room: "));
    }

    @Test
    void are_not_reported_without_end() {
      var guests = "[" + "{\"name\":\"B\"},".repeat(99) + "{\"name\":\"B\"}]";
      assertThat(reason(book("1", "A1", "null", guests)).lines()).hasSize(21);
    }

    static class Broken {

      @ToolMethod("Goes.")
      String go(@Schema(description = "Where.", pattern = "[") String where) {
        return where;
      }
    }

    @Test
    void have_to_make_sense() {
      var broken = new Broken();
      assertThatThrownBy(() -> AnnotatedTools.of(broken))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Broken.go");
    }

    static final class Agency {

      private final SchemaViolationException thrown;

      Agency(SchemaViolationException thrown) {
        this.thrown = thrown;
      }

      @ToolMethod("Asks the hotel.")
      String ask() {
        throw thrown;
      }
    }

    @Test
    void of_something_that_the_method_calls_are_not_the_models_business() {
      var elsewhere =
          new SchemaViolationException(
              Hotel.class.getDeclaredMethods()[0], List.of(new SchemaViolation("/x", "wrong")));
      var tools = Toolbox.of(AnnotatedTools.of(new Agency(elsewhere)));
      var call = call("ask", "{}");
      assertThatThrownBy(() -> tools.call(call))
          .isInstanceOf(MethodInvocationException.class)
          .hasCause(elsewhere);
    }

    @Test
    void of_something_that_a_resolver_calls_are_not_the_models_business_either() {
      var elsewhere =
          new SchemaViolationException(
              Hotel.class.getDeclaredMethods()[0], List.of(new SchemaViolation("/x", "wrong")));
      ParameterResolver<ToolCall> keys =
          info ->
              info.hasAnnotation(Key.class)
                  ? Optional.of(_ -> {
                    throw elsewhere;
                  })
                  : Optional.empty();
      var bank = new Values_the_model_never_sees.Bank();
      var tools = Toolbox.of(AnnotatedTools.of(bank, config -> config.resolver(keys)));
      var call = call("pay", "{\"amount\":5}");
      assertThatThrownBy(() -> tools.call(call)).isSameAs(elsewhere);
    }
  }

  @Nested
  class Limits_from_jakarta_validation {

    record Diner(@Schema(description = "Who.") @NotBlank String name) {}

    static class Restaurant {

      private int bookings;

      @ToolMethod("Books a table.")
      String book(
          @Schema(description = "How many people.") @Min(1) @Max(12) int people,
          @Schema(description = "Which table.") @Pattern(regexp = "[A-Z][0-9]") String table,
          @Schema(description = "What to know.") Optional<@Size(max = 5) String> note,
          @Schema(description = "Who comes.") @Size(max = 2) List<Diner> diners) {
        bookings++;
        return people + table + note + diners.size();
      }
    }

    private final Restaurant restaurant = new Restaurant();

    private ToolResult book(String people, String table, String note, String diners) {
      return result(
          restaurant,
          "book",
          "{\"people\":%s,\"table\":\"%s\",\"note\":%s,\"diners\":%s}"
              .formatted(people, table, note, diners));
    }

    @Test
    void are_told_to_the_model() {
      var properties = schema(restaurant).path("properties");
      assertThat(properties.path("people").path("description").asString())
          .isEqualTo("How many people.");
      assertThat(properties.path("people").path("minimum").asInt()).isEqualTo(1);
      assertThat(properties.path("people").path("maximum").asInt()).isEqualTo(12);
      assertThat(properties.path("table").path("pattern").asString()).isEqualTo("^[A-Z][0-9]$");
      assertThat(properties.path("diners").path("maxItems").asInt()).isEqualTo(2);
    }

    @Test
    void let_through_what_fits() {
      assertThat(book("12", "B1", "\"quiet\"", "[{\"name\":\"Al\"}]"))
          .isEqualTo(said("12B1Optional[quiet]1"));
      assertThat(book("1", "C2", "null", "[]")).isEqualTo(said("1C2Optional.empty0"));
    }

    @ParameterizedTest
    @CsvSource(
        quoteCharacter = '`',
        value = {
          "/people, 0, A1, null, []",
          "/people, 13, A1, null, []",
          "/table, 1, A12, null, []",
          "/note, 1, A1, `\"by the window\"`, []",
          "/diners/0/name, 1, A1, null, `[{\"name\":\" \"}]`",
          "/diners, 1, A1, null, `[{\"name\":\"A\"},{\"name\":\"B\"},{\"name\":\"C\"}]`"
        })
    void keep_out_what_does_not(
        String where, String people, String table, String note, String diners) {
      assertThat(reason(book(people, table, note, diners)))
          .startsWith("The arguments do not fit:\n" + where + ": ");
      assertThat(restaurant.bookings).isZero();
    }

    static class Archive {

      @ToolMethod("Finds what happened.")
      String find(@Schema(description = "On what day.") @Past LocalDate day) {
        return day.toString();
      }
    }

    @Test
    void are_refused_if_a_schema_cannot_say_them() {
      var archive = new Archive();
      assertThatThrownBy(() -> AnnotatedTools.of(archive))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContainingAll("Archive.find", "day", "@Past");
    }

    static class Kitchen {

      record Dish(@Size(max = 3) String name) {}

      @ToolMethod("Cooks.")
      Dish cook(@Max(1) ToolCall call) {
        return new Dish("noodles");
      }
    }

    @Test
    void only_describe_what_comes_back() {
      var kitchen = new Kitchen();
      var output = AnnotatedTools.of(kitchen).tools().getFirst().descriptor().output();
      assertThat(output.orElseThrow().json()).contains("\"maxLength\":3");
      assertThat(result(kitchen, "cook", "{}")).isEqualTo(said("{\"name\":\"noodles\"}"));
    }
  }

  @Nested
  class Results {

    static final class Gallery {

      private final Supplier<Object> made;

      Gallery(Supplier<Object> made) {
        this.made = made;
      }

      @ToolMethod("Shows it.")
      Object show() {
        return made.get();
      }
    }

    private static ToolResult shown(Object made) {
      return result(new Gallery(() -> made), "show", "{}");
    }

    private static ToolResult holding(ToolResultContent... content) {
      return new ToolResult("1", List.of(content), false);
    }

    private static final Media PICTURE = Media.of("image/png", new byte[] {1, 2, 3});

    @Test
    void are_text_as_it_is() {
      assertThat(shown("two\n\"words\"")).isEqualTo(said("two\n\"words\""));
      assertThat(shown(new StringBuilder("built"))).isEqualTo(said("built"));
    }

    @Test
    void may_be_nothing() {
      assertThat(shown(null)).isEqualTo(holding());
      assertThat(shown("")).isEqualTo(holding());
      assertThat(shown(Optional.empty())).isEqualTo(holding());
    }

    @Test
    void are_what_an_optional_holds() {
      assertThat(shown(Optional.of("here"))).isEqualTo(said("here"));
      assertThat(shown(Optional.of(PICTURE))).isEqualTo(holding(PICTURE));
    }

    @Test
    void are_pictures_and_words_as_they_are() {
      assertThat(shown(PICTURE)).isEqualTo(holding(PICTURE));
      assertThat(shown(List.of(new Text("This:"), PICTURE)))
          .isEqualTo(holding(new Text("This:"), PICTURE));
    }

    @Test
    void are_json_otherwise() {
      assertThat(shown(new Item("a", 2))).isEqualTo(said("{\"title\":\"a\",\"how_many\":2}"));
      assertThat(shown(Map.of("n", new BigDecimal("1.50")))).isEqualTo(said("{\"n\":1.50}"));
      assertThat(shown(List.of("a", "b"))).isEqualTo(said("[\"a\",\"b\"]"));
      assertThat(shown(List.of())).isEqualTo(said("[]"));
      assertThat(shown(List.of(PICTURE, 1)).content()).hasOnlyElementsOfType(Text.class);
      assertThat(shown(true)).isEqualTo(said("true"));
      assertThat(shown(Fit.LARGE)).isEqualTo(said("\"LARGE\""));
    }

    static class Careful {

      @ToolMethod("Opens a file.")
      ToolResult open(ToolCall call, @Schema(description = "Which.") String file) {
        return ToolResult.failed(call, "There is no " + file + ".");
      }
    }

    @Test
    void may_be_made_by_the_method_itself() {
      assertThat(result(new Careful(), "open", "{\"file\":\"a.txt\"}"))
          .isEqualTo(failed("There is no a.txt."));
      assertThat(schema(new Careful()).path("properties").propertyNames()).containsExactly("file");
    }
  }

  @Nested
  class Exceptions {

    static final class Faulty {

      private final Exception thrown;

      Faulty(Exception thrown) {
        this.thrown = thrown;
      }

      @ToolMethod("Breaks.")
      String go() throws Exception {
        throw thrown;
      }
    }

    @Test
    void of_the_method_are_thrown() {
      var tools = Toolbox.of(AnnotatedTools.of(new Faulty(new IllegalStateException("lost"))));
      var call = call("go", "{}");
      assertThatThrownBy(() -> tools.call(call))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("lost");
    }

    @Test
    void that_are_checked_are_thrown_too() {
      var lost = new IOException("lost");
      var tools = Toolbox.of(AnnotatedTools.of(new Faulty(lost)));
      var call = call("go", "{}");
      assertThatThrownBy(() -> tools.call(call))
          .isInstanceOf(MethodInvocationException.class)
          .hasCause(lost);
    }

    @Test
    void that_look_like_a_bad_argument_are_still_thrown() {
      var inner = new ParameterResolutionException(Reason.INVALID);
      var tools = Toolbox.of(AnnotatedTools.of(new Faulty(inner)));
      var call = call("go", "{}");
      assertThatThrownBy(() -> tools.call(call))
          .isInstanceOf(MethodInvocationException.class)
          .hasCause(inner);
    }
  }

  @Nested
  class Values_the_model_never_sees {

    static class Bank {

      private int payments;

      @ToolMethod("Pays.")
      String pay(@Key String key, @Schema(description = "How much.") int amount) {
        payments++;
        return key + ":" + amount;
      }
    }

    private static final ScopedValue<String> CURRENT = ScopedValue.newInstance();

    private static Tool pay(Bank bank, ParameterResolver.Binding<ToolCall> binding) {
      ParameterResolver<ToolCall> keys =
          info -> info.hasAnnotation(Key.class) ? Optional.of(binding) : Optional.empty();
      return AnnotatedTools.of(bank, config -> config.resolver(keys)).tools().getFirst();
    }

    @Test
    void come_from_a_resolver_and_are_not_in_the_schema() {
      var tool = pay(new Bank(), call -> "key-" + call.id());
      var schema = schema(tool);
      assertThat(schema.path("properties").propertyNames()).containsExactly("amount");
      assertThat(schema.path("required").valueStream().map(JsonNode::asString))
          .containsExactly("amount");
      assertThat(tool.call(call("pay", "{\"amount\":5}"))).isEqualTo(said("key-1:5"));
    }

    @Test
    void cannot_be_filled_in_by_the_model() {
      var tool = pay(new Bank(), _ -> "ours");
      assertThat(tool.call(call("pay", "{\"amount\":5,\"key\":\"theirs\"}")))
          .isEqualTo(said("ours:5"));
    }

    @Test
    void may_be_bound_around_the_call() {
      var tool = pay(new Bank(), _ -> CURRENT.get());
      var call = call("pay", "{\"amount\":5}");
      assertThat(ScopedValue.where(CURRENT, "scoped").call(() -> tool.call(call)))
          .isEqualTo(said("scoped:5"));
    }

    @Test
    void are_no_fault_of_the_model_when_they_are_missing() {
      var bank = new Bank();
      var tool = pay(bank, _ -> null);
      var call = call("pay", "{\"amount\":5}");
      assertThatThrownBy(() -> tool.call(call)).isInstanceOf(ParameterResolutionException.class);
      assertThat(bank.payments).isZero();
    }

    @Test
    void are_asked_for_in_order() {
      ParameterResolver<Object> first =
          info -> info.hasAnnotation(Key.class) ? Optional.of(_ -> "first") : Optional.empty();
      ParameterResolver<ToolCall> second =
          info -> info.hasAnnotation(Key.class) ? Optional.of(_ -> "second") : Optional.empty();
      var tool =
          AnnotatedTools.of(
                  new Bank(), config -> config.mapper(MAPPER).resolver(first).resolver(second))
              .tools()
              .getFirst();
      assertThat(tool.call(call("pay", "{\"amount\":5}"))).isEqualTo(said("first:5"));
    }

    @Test
    void are_noticed_when_their_resolver_was_forgotten() {
      var bank = new Bank();
      assertThatThrownBy(() -> AnnotatedTools.of(bank))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContainingAll("Bank.pay", "key", "resolver");
    }
  }
}
