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
package org.jwcarman.varve.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.openai.core.ObjectMappers;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jwcarman.varve.Schema;

/** What OpenAI is sent, so that it can hold a model to it. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class OpenAiSchemasTest {

  private static JsonNode json(String text) {
    try {
      return ObjectMappers.jsonMapper().readTree(text);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException(text, e);
    }
  }

  private static JsonNode sent(OpenAiSchemas.Projected projected) {
    return ObjectMappers.jsonMapper().valueToTree(projected.schema());
  }

  /** An object with one property, {@code it}. */
  private static String object(String property, String required) {
    return "{'type':'object','properties':{'it':%s},'required':[%s]}"
        .formatted(property, required)
        .replace('\'', '"');
  }

  /** What becomes of a property that may be left out. */
  private static JsonNode optional(String property) {
    var projected = OpenAiSchemas.strict(new Schema(object(property, "")));
    assertThat(projected.keyword()).isEmpty();
    var sent = sent(projected);
    assertThat(sent.get("required")).isEqualTo(json("[\"it\"]"));
    assertThat(sent.get("additionalProperties")).isEqualTo(json("false"));
    return sent.at("/properties/it");
  }

  /** What becomes of a property that is always there. */
  private static JsonNode required(String property) {
    var projected = OpenAiSchemas.strict(new Schema(object(property, "'it'")));
    assertThat(projected.keyword()).isEmpty();
    return sent(projected).at("/properties/it");
  }

  private static JsonNode quoted(String text) {
    return json(text.replace('\'', '"'));
  }

  @Nested
  class A_property_that_may_be_left_out {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = {
          "{'type':'string'}             | {'type':['string','null']}",
          "{'type':['string','integer']} | {'type':['string','integer','null']}",
          "{'type':'string','enum':['a']} | {'type':['string','null'],'enum':['a',null]}",
          "{'type':'string','enum':['a',null]} | {'type':['string','null'],'enum':['a',null]}",
          "{'type':['string','null'],'enum':['a']} | {'type':['string','null'],'enum':['a',null]}",
          "{'enum':['a',1]}              | {'enum':['a',1,null]}",
          "{'const':'a'} | {'anyOf':[{'const':'a','type':'string'},{'type':'null'}]}",
          "{'$ref':'#/$defs/a'} | {'anyOf':[{'$ref':'#/$defs/a'},{'type':'null'}]}",
          "{'oneOf':[{'type':'string'}]}"
              + " | {'anyOf':[{'anyOf':[{'type':'string'}]},{'type':'null'}]}"
        })
    void may_be_null_instead(String given, String expected) {
      assertThat(optional(given)).isEqualTo(quoted(expected));
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = {
          "{'type':'null'}",
          "{'type':['string','null']}",
          "{'type':['string','null'],'enum':['a',null]}",
          "{'anyOf':[{'type':'string'},{'type':'null'}]}"
        })
    void stays_as_it_was_if_it_already_could(String given) {
      assertThat(optional(given)).isEqualTo(quoted(given));
    }
  }

  @Nested
  class A_property_that_is_always_there {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = {
          "{'const':'a'}   | {'const':'a','type':'string'}",
          "{'const':true}  | {'const':true,'type':'boolean'}",
          "{'const':1}     | {'const':1,'type':'integer'}",
          "{'const':10000000000} | {'const':10000000000,'type':'integer'}",
          "{'const':100000000000000000000} | {'const':100000000000000000000,'type':'integer'}",
          "{'const':1.5}   | {'const':1.5,'type':'number'}",
          "{'enum':['a','b']} | {'enum':['a','b'],'type':'string'}"
        })
    void is_given_the_type_that_its_values_have(String given, String expected) {
      assertThat(required(given)).isEqualTo(quoted(expected));
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = {"{'enum':['a',1]}", "{'enum':[]}", "{'enum':[null,'a']}", "{'title':'Any'}"})
    void is_given_no_type_if_that_would_be_a_guess(String given) {
      assertThat(required(given)).isEqualTo(quoted(given));
    }
  }

  @Test
  void whatever_is_inside_is_closed_too() {
    String inner = "{'type':'object','properties':{'a':{'type':'string'}},'required':['a']}";
    String closed = inner.replace("['a']}", "['a'],'additionalProperties':false}");
    assertThat(required("{'type':'array','items':" + inner + "}"))
        .isEqualTo(quoted("{'type':'array','items':" + closed + "}"));
    assertThat(required("{'oneOf':[" + inner + "]}"))
        .isEqualTo(quoted("{'anyOf':[" + closed + "]}"));
    var root =
        "{'type':'object','properties':{},'required':[],'additionalProperties':false,"
            + "'$defs':{'a':%s}}";
    var projected = OpenAiSchemas.strict(new Schema(root.formatted(inner).replace('\'', '"')));
    assertThat(sent(projected)).isEqualTo(quoted(root.formatted(closed)));
  }

  @Test
  void an_object_with_nothing_in_it_is_closed() {
    var projected = OpenAiSchemas.strict(new Schema("{\"type\":[\"object\"]}"));
    assertThat(projected.strict()).isTrue();
    assertThat(sent(projected))
        .isEqualTo(quoted("{'type':['object'],'additionalProperties':false}"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "{'type':'array','items':{'type':'string'}} | array at the root",
        "{'type':['string','null']}   | [string, null] at the root",
        "{'title':'Any'}              | no type at the root",
        "{'oneOf':[{'type':'object'}]} | oneOf at the root",
        "{'anyOf':[{'type':'object'}]} | anyOf at the root",
        "{'$ref':'#/$defs/a'}         | $ref at the root",
        "{'type':'object','not':{}}   | not",
        "{'type':'object','additionalProperties':true} | additionalProperties",
        "{'type':'object','anyOf':[],'oneOf':[]} | oneOf",
        "{'type':'object','properties':{'a':{'type':'string'},'b':{'not':{}}}} | not",
        "{'type':'object','$defs':{'a':{'allOf':[]}}} | allOf",
        "{'type':'object','anyOf':[{'minLength':1}]} | minLength",
        "{'type':'object','oneOf':[{'maxLength':1}]} | maxLength",
        "{'type':'object','properties':{'a':{'items':{'uniqueItems':true}}}} | uniqueItems"
      })
  void what_cannot_be_enforced_is_sent_as_it_was(String given, String keyword) {
    var projected = OpenAiSchemas.strict(new Schema(given.replace('\'', '"')));
    assertThat(projected.keyword()).contains(keyword);
    assertThat(projected.strict()).isFalse();
    assertThat(sent(projected)).isEqualTo(quoted(given));
  }

  @Test
  void what_is_not_json_is_not_a_schema() {
    var broken = new Schema("{");
    assertThatThrownBy(() -> OpenAiSchemas.strict(broken))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("not a JSON Schema: {");
  }
}
