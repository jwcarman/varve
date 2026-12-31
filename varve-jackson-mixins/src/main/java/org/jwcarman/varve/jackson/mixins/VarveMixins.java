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
package org.jwcarman.varve.jackson.mixins;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonSubTypes.Type;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.Block.AnswerContent;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.InputContent;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.ToolCallContent;
import org.jwcarman.varve.Block.ToolResultContent;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.Exchange;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.InferenceResult.Answer;
import org.jwcarman.varve.InferenceResult.Failure;
import org.jwcarman.varve.InferenceResult.Refusal;
import org.jwcarman.varve.InferenceResult.ToolCalls;
import org.jwcarman.varve.InferenceResult.Truncated;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;
import org.jwcarman.varve.Turn.Result.Answered;
import org.jwcarman.varve.Turn.Result.Failed;
import org.jwcarman.varve.Turn.Result.Refused;
import org.jwcarman.varve.Usage;

/**
 * What a saved conversation looks like. Only the modules for each Jackson need this.
 *
 * <p>Every name is written out, so that renaming something in Java changes nothing that was saved,
 * and neither does how an application names its own properties. A name here may never change.
 */
public final class VarveMixins {

  private static final String TYPE = "type";

  private static final Map<Class<?>, Class<?>> ALL =
      Map.ofEntries(
          Map.entry(Block.class, Blocks.class),
          Map.entry(Text.class, Words.class),
          Map.entry(Commentary.class, Words.class),
          Map.entry(ToolCall.class, Call.class),
          Map.entry(VendorData.class, Data.class),
          Map.entry(Media.class, File.class),
          Map.entry(Section.class, Labelled.class),
          Map.entry(ToolResult.class, CallResult.class),
          Map.entry(Exchange.class, Exchanged.class),
          Map.entry(Turn.class, Turned.class),
          Map.entry(Turn.Result.class, TurnResults.class),
          Map.entry(Answered.class, TurnAnswer.class),
          Map.entry(InferenceResult.class, InferenceResults.class),
          Map.entry(Answer.class, SaidByModel.class),
          Map.entry(Truncated.class, SaidByModel.class),
          Map.entry(ToolCalls.class, WantedByModel.class),
          Map.entry(Refusal.class, Reason.class),
          Map.entry(Failure.class, Failing.class),
          Map.entry(Usage.class, Used.class));

  private VarveMixins() {}

  /** Each of Varve's types, and what holds the annotations for it. */
  public static Map<Class<?>, Class<?>> all() {
    return ALL;
  }

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = TYPE)
  @JsonSubTypes({
    @Type(value = Text.class, name = "text"),
    @Type(value = Commentary.class, name = "commentary"),
    @Type(value = ToolCall.class, name = "tool_call"),
    @Type(value = VendorData.class, name = "vendor_data"),
    @Type(value = Media.class, name = "media")
  })
  private interface Blocks {}

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = TYPE)
  @JsonSubTypes({
    @Type(value = Answered.class, name = "answered"),
    @Type(value = Failed.class, name = "failed"),
    @Type(value = Refused.class, name = "refused")
  })
  private interface TurnResults {}

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = TYPE)
  @JsonSubTypes({
    @Type(value = Answer.class, name = "answer"),
    @Type(value = ToolCalls.class, name = "tool_calls"),
    @Type(value = Truncated.class, name = "truncated"),
    @Type(value = Refusal.class, name = "refusal"),
    @Type(value = Failure.class, name = "failure")
  })
  private interface InferenceResults {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Words {
    @JsonProperty("text")
    String text();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Call {
    @JsonProperty("id")
    String id();

    @JsonProperty("tool")
    String tool();

    @JsonProperty("arguments")
    String arguments();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Data {
    @JsonProperty("vendor")
    String vendor();

    @JsonProperty("payload")
    String payload();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface File {
    @JsonProperty("mediaType")
    String mediaType();

    @JsonProperty("data")
    String data();

    @JsonProperty("name")
    Optional<String> name();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Labelled {
    @JsonProperty("kind")
    String kind();

    @JsonProperty("text")
    String text();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface CallResult {
    @JsonProperty("callId")
    String callId();

    @JsonProperty("content")
    List<ToolResultContent> content();

    @JsonProperty("failed")
    boolean failed();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Exchanged {
    @JsonProperty("request")
    List<ToolCallContent> request();

    @JsonProperty("results")
    List<ToolResult> results();

    @JsonProperty("ambient")
    List<Section> ambient();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Turned {
    @JsonProperty("input")
    List<InputContent> input();

    @JsonProperty("ambient")
    List<Section> ambient();

    @JsonProperty("exchanges")
    List<Exchange> exchanges();

    @JsonProperty("result")
    Optional<Turn.Result> result();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface TurnAnswer {
    @JsonProperty("content")
    List<AnswerContent> content();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface SaidByModel {
    @JsonProperty("content")
    List<AnswerContent> content();

    @JsonProperty("usage")
    Usage usage();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface WantedByModel {
    @JsonProperty("content")
    List<ToolCallContent> content();

    @JsonProperty("usage")
    Usage usage();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Reason {
    @JsonProperty("reason")
    String reason();

    @JsonProperty("usage")
    Usage usage();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Failing {
    @JsonProperty("kind")
    Failure.Kind kind();

    @JsonProperty("reason")
    String reason();

    @JsonProperty("usage")
    Usage usage();
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  private interface Used {
    @JsonProperty("model")
    String model();

    @JsonProperty("input")
    OptionalInt input();

    @JsonProperty("output")
    OptionalInt output();

    @JsonProperty("cacheRead")
    OptionalInt cacheRead();

    @JsonProperty("cacheWrite")
    OptionalInt cacheWrite();

    @JsonProperty("reasoning")
    OptionalInt reasoning();
  }
}
