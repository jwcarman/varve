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
package org.jwcarman.varve.live;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.jwcarman.varve.tool.annotation.ToolMethod;

/** Tools with every shape of argument and result that people are likely to want. */
final class Shop {

  enum Size {
    SMALL,
    LARGE
  }

  record Item(
      @Schema(description = "What it is, in one lower case word, in the singular") String product,
      @Schema(description = "How many") int quantity,
      @Schema(description = "Which size") Size size) {}

  record Address(
      @Schema(description = "The street and number") String street,
      @Schema(description = "The town") String town,
      @Schema(description = "Who to ask for, if anybody was named") Optional<String> recipient) {}

  record Order(
      @Schema(description = "Everything that is ordered") List<Item> items,
      @Schema(description = "Where it goes") Address address,
      @Schema(description = "The day it is wanted") LocalDate wanted) {}

  record Placed(
      @Schema(description = "The number of the new order") int orderNumber,
      @Schema(description = "What was ordered") List<Item> items,
      @Schema(description = "Why it may be late, if it may be") Optional<String> warning) {}

  record Labelled(int orderNumber, Map<String, String> labels) {}

  static final int NEW_ORDER = 4817;

  final List<Integer> lookedUp = new ArrayList<>();
  final List<Order> placed = new ArrayList<>();
  final List<@Nullable String> notes = new ArrayList<>();
  final List<Labelled> labelled = new ArrayList<>();

  @ToolMethod("Reads an order that was placed earlier. You cannot know what is in it without this.")
  String readOrder(@Parameter(description = "The number of the order") int orderNumber) {
    lookedUp.add(orderNumber);
    return "Order " + orderNumber + ": 37 chairs, 1200 each";
  }

  @ToolMethod("Places a new order, and says what its number is.")
  Placed placeOrder(
      @Parameter(description = "What to order, and where to send it") Order order,
      @Parameter(description = "A note for the driver, if there is one") @Nullable String note) {
    placed.add(order);
    notes.add(note);
    return new Placed(NEW_ORDER, order.items(), Optional.empty());
  }

  @ToolMethod("Puts labels on an order that was already placed.")
  void labelOrder(
      @Parameter(description = "The number of the order") int orderNumber,
      @Parameter(description = "The value of each label, by its name") Map<String, String> labels) {
    labelled.add(new Labelled(orderNumber, labels));
  }
}
