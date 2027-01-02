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
package org.jwcarman.varve.bedrock;

import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.TreeMap;
import org.jwcarman.varve.InferenceNarrator;
import org.jwcarman.varve.observation.InferenceObservation;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockDeltaEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStartEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamMetadataEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamOutput;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.MessageStopEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningContentBlockDelta;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningTextBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceTier;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlockStart;

/** Puts an answer that comes in pieces back together, and tells whoever listens. */
final class Pieces {

  /** One block. Nothing says beforehand which kind it will be, unless it is a call. */
  private static final class Part {

    private ToolUseBlockStart call;
    private final StringBuilder arguments = new StringBuilder();
    private final StringBuilder words = new StringBuilder();
    private final StringBuilder thought = new StringBuilder();
    private final ByteArrayOutputStream redacted = new ByteArrayOutputStream();
    private String signature;
    private boolean thinking;

    ContentBlock whole() {
      if (call != null) {
        return ContentBlock.fromToolUse(
            ToolUseBlock.builder()
                .toolUseId(call.toolUseId())
                .name(call.name())
                .input(input())
                .build());
      }
      if (redacted.size() > 0) {
        return ContentBlock.fromReasoningContent(
            ReasoningContentBlock.fromRedactedContent(
                SdkBytes.fromByteArray(redacted.toByteArray())));
      }
      return thinking
          ? ContentBlock.fromReasoningContent(
              ReasoningContentBlock.fromReasoningText(
                  ReasoningTextBlock.builder()
                      .text(thought.toString())
                      .signature(signature)
                      .build()))
          : ContentBlock.fromText(words.toString());
    }

    /** Left as mere text if nobody can read it, which arguments never are. */
    private Document input() {
      String written = arguments.toString();
      return written.isBlank()
          ? Document.fromMap(Map.of())
          : Json.object(written).map(Json::document).orElseGet(() -> Document.fromString(written));
    }
  }

  private final InferenceNarrator narrator;
  private final InferenceObservation seen;
  private final Map<Integer, Part> parts = new TreeMap<>();
  private String stopReason;
  private TokenUsage usage;
  private ServiceTier serviceTier;

  Pieces(InferenceNarrator narrator, InferenceObservation seen) {
    this.narrator = narrator;
    this.seen = seen;
  }

  void hear(ConverseStreamOutput event) {
    if (saysSomething(event)) {
      seen.chunk();
    }
    switch (event) {
      case ContentBlockStartEvent it when it.start() != null && it.start().toolUse() != null ->
          part(it.contentBlockIndex()).call = it.start().toolUse();
      case ContentBlockDeltaEvent it when it.delta() != null -> delta(it);
      case MessageStopEvent it -> stopReason = it.stopReasonAsString();
      case ConverseStreamMetadataEvent it -> {
        usage = it.usage();
        serviceTier = it.serviceTier();
      }
      default -> {
        // Nothing that matters here.
      }
    }
  }

  private static boolean saysSomething(ConverseStreamOutput event) {
    return switch (event) {
      case ContentBlockStartEvent it when it.start() != null && it.start().toolUse() != null ->
          some(it.start().toolUse().name());
      case ContentBlockDeltaEvent it when it.delta() != null -> {
        var delta = it.delta();
        var thought = delta.reasoningContent();
        yield some(delta.text())
            || (delta.toolUse() != null && some(delta.toolUse().input()))
            || (thought != null && (some(thought.text()) || thought.redactedContent() != null));
      }
      default -> false;
    };
  }

  private static boolean some(String text) {
    return text != null && !text.isEmpty();
  }

  private Part part(Integer index) {
    return parts.computeIfAbsent(index == null ? 0 : index, _ -> new Part());
  }

  private void delta(ContentBlockDeltaEvent event) {
    var part = part(event.contentBlockIndex());
    var delta = event.delta();
    if (delta.text() != null && !delta.text().isEmpty()) {
      part.words.append(delta.text());
      narrator.text(delta.text());
    }
    if (delta.toolUse() != null && delta.toolUse().input() != null) {
      part.arguments.append(delta.toolUse().input());
    }
    if (delta.reasoningContent() != null) {
      thought(part, delta.reasoningContent());
    }
  }

  private void thought(Part part, ReasoningContentBlockDelta delta) {
    part.thinking = true;
    if (delta.signature() != null) {
      part.signature = delta.signature();
    }
    if (delta.redactedContent() != null) {
      part.redacted.writeBytes(delta.redactedContent().asByteArrayUnsafe());
    }
    if (delta.text() != null && !delta.text().isEmpty()) {
      part.thought.append(delta.text());
      narrator.thinking(delta.text());
    }
  }

  /** Whether all of the answer is here. What it used comes after that. */
  boolean finished() {
    return stopReason != null;
  }

  /** Whether there is nothing left to come. */
  boolean counted() {
    return finished() && usage != null;
  }

  TokenUsage usage() {
    return usage;
  }

  /** As it would have come all at once. */
  ConverseResponse whole() {
    var message =
        Message.builder().content(parts.values().stream().map(Part::whole).toList()).build();
    return ConverseResponse.builder()
        .output(ConverseOutput.fromMessage(message))
        .stopReason(stopReason)
        .usage(usage)
        .serviceTier(serviceTier)
        .build();
  }
}
