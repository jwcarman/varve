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

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jwcarman.varve.Block;
import org.jwcarman.varve.InferenceResult;
import org.jwcarman.varve.Turn;

@DisplayNameGeneration(ReplaceUnderscores.class)
class VarveMixinsTest {

  @ParameterizedTest
  @ValueSource(classes = {Block.class, Turn.Result.class, InferenceResult.class})
  void gives_every_kind_a_name_of_its_own(Class<?> sealed) {
    var named = VarveMixins.all().get(sealed).getAnnotation(JsonSubTypes.class).value();

    assertThat(named).extracting(JsonSubTypes.Type::value).hasSameElementsAs(kinds(sealed));
    assertThat(named).extracting(JsonSubTypes.Type::name).doesNotHaveDuplicates();
  }

  @ParameterizedTest
  @MethodSource("records")
  void names_every_part_of_a_record(Class<?> type) throws NoSuchMethodException {
    for (var part : type.getRecordComponents()) {
      var accessor = VarveMixins.all().get(type).getDeclaredMethod(part.getName());

      assertThat(accessor.getAnnotation(JsonProperty.class).value()).isNotEmpty();
    }
  }

  @Test
  void leaves_no_kind_out() {
    assertThat(records())
        .containsAll(
            Stream.of(Block.class, Turn.Result.class, InferenceResult.class)
                .flatMap(it -> kinds(it).stream())
                .filter(it -> it.getRecordComponents().length > 0)
                .toList());
  }

  private static List<Class<?>> records() {
    return VarveMixins.all().keySet().stream().filter(Class::isRecord).toList();
  }

  /** The records, however far down. */
  private static Set<Class<?>> kinds(Class<?> type) {
    return type.isRecord()
        ? Set.of(type)
        : Arrays.stream(type.getPermittedSubclasses())
            .flatMap(it -> kinds(it).stream())
            .collect(Collectors.toSet());
  }
}
