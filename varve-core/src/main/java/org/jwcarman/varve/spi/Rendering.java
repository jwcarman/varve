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
package org.jwcarman.varve.spi;

import static java.util.regex.Pattern.CASE_INSENSITIVE;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.Block.Commentary;
import org.jwcarman.varve.Block.Media;
import org.jwcarman.varve.Block.Text;
import org.jwcarman.varve.Block.ToolCall;
import org.jwcarman.varve.Block.VendorData;
import org.jwcarman.varve.Exchange;
import org.jwcarman.varve.InferenceContext;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.Schema;
import org.jwcarman.varve.Section;
import org.jwcarman.varve.ToolResult;
import org.jwcarman.varve.Turn;

/** For whoever implements a provider: how what no vendor has a place for is put into words. */
public final class Rendering {

  /** Stands where the answer to a turn that failed would be. */
  public static final String FAILED_TURN = "The previous attempt to answer did not complete.";

  /**
   * For the very end of a request in which {@link #shape} was said, since some models have
   * forgotten it by then.
   */
  public static final String SHAPE_REMINDER =
      "If you have what you need, answer with nothing but the JSON, with no words around it and no"
          + " code block.";

  /** Space, or what nobody sees. It never gives any back, or a long one would take forever. */
  private static final String GAP = "[\\s\\p{Z}\\p{C}]*+";

  /** The beginning of a tag that {@link #written} writes, however it is spelled. */
  private static final Pattern TAG =
      Pattern.compile(
          Stream.of("summary", "state", "memory", "ambient")
              .map(it -> String.join("\\p{C}*+", it.split("")))
              .collect(
                  Collectors.joining("|", "<(?=" + GAP + "(?:/" + GAP + ")?(?:", ")(?![\\w-]))")),
          CASE_INSENSITIVE);

  private Rendering() {}

  /**
   * Each section in a tag that says which stratum it is from, or nothing if there are none. Such a
   * tag in the text itself is escaped, so that what was only recalled cannot pass for anything
   * else.
   */
  public static String written(String stratum, List<Section> sections) {
    return sections.stream()
        .map(it ->
            "<%s kind=\"%s\">\n%s\n</%s>"
                .formatted(stratum, it.kind(), inert(it.text().strip()), stratum))
        .collect(Collectors.joining("\n\n"));
  }

  private static String inert(String text) {
    return TAG.matcher(text).replaceAll("&lt;");
  }

  /** What is known, for the beginning of the active turn. */
  public static String known(InferenceContext context) {
    return joined(written("state", context.state()), written("memory", context.memory()));
  }

  /**
   * What merely happened to be so along the way: first what goes after the input, and then what
   * goes after the results of each exchange. Blank where there is nothing the model was not already
   * told.
   */
  public static List<String> ambient(Turn active) {
    Map<String, Section> told = new HashMap<>();
    return Stream.concat(
            Stream.of(active.ambient()), active.exchanges().stream().map(Exchange::ambient))
        .map(now -> written("ambient", news(now, told)))
        .toList();
  }

  /** In a loop, since each depends on what came before it. */
  private static List<Section> news(List<Section> now, Map<String, Section> told) {
    List<Section> news = new ArrayList<>();
    for (var section : now) {
      if (!section.equals(told.put(section.kind(), section))) {
        news.add(section);
      }
    }
    return news;
  }

  /** Those that say anything, with a blank line between. */
  public static String joined(String... parts) {
    return Stream.of(parts).filter(it -> !it.isEmpty()).collect(Collectors.joining("\n\n"));
  }

  /**
   * The shape of an answer, for the instructions of a model that would no longer call tools, or
   * make up what they would have told it, if the vendor enforced it.
   */
  public static String shape(Schema shape) {
    return "Your answer is read by a program. Call whatever tools you need first. Then answer with"
        + " nothing but JSON, with no words around it and no code block. It has to be your answer"
        + " itself, filled in, and not a schema. This is the JSON Schema that it has to match:\n"
        + shape.json();
  }

  /**
   * JSON that a model was only told the shape of, without the code block it may have put around.
   */
  public static String unfenced(String json) {
    var bare = new StringBuilder();
    unfenced(bare::append).text(json);
    return bare.toString();
  }

  /** The same for one that hears it piece by piece. Good for a single result. */
  public static InferenceNarrator unfenced(InferenceNarrator narrator) {
    return new Unfenced(narrator);
  }

  /** Better than an error, which would come again on every call while it is in the history. */
  public static String omitted(Media media) {
    return "["
        + media.name().orElse("something")
        + " ("
        + media.mediaType()
        + ") cannot be shown to you]";
  }

  /** What was said aloud, in words alone. */
  public static String said(List<? extends Block> content) {
    return content.stream()
        .<String>mapMulti((block, found) -> {
          switch (block) {
            case Text(String text) -> found.accept(text);
            case Commentary(String text) -> found.accept(text);
            case Media media -> found.accept(omitted(media));
            case ToolCall _, VendorData _ -> {
              // Neither is something it said.
            }
          }
        })
        .collect(Collectors.joining());
  }

  /** For a vendor with nowhere to say that a tool failed. */
  public static String said(ToolResult result) {
    return result.failed() ? "Error: " + said(result.content()) : said(result.content());
  }
}
