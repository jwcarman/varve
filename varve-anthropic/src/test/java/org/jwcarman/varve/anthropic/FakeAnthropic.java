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
package org.jwcarman.varve.anthropic;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.ObjectMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Answers on a real socket, and remembers what it was sent. */
final class FakeAnthropic implements AutoCloseable {

  @FunctionalInterface
  interface Reply {
    void to(HttpExchange exchange) throws IOException;
  }

  final List<JsonNode> received = new CopyOnWriteArrayList<>();

  /** The betas each request asked for. */
  final List<String> betas = new CopyOnWriteArrayList<>();

  final String url;
  final AnthropicClient client;
  private final HttpServer server;

  FakeAnthropic(Reply reply) throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext(
        "/",
        exchange -> {
          received.add(
              ObjectMappers.jsonMapper().readTree(exchange.getRequestBody().readAllBytes()));
          var asked = exchange.getRequestHeaders().get("anthropic-beta");
          betas.add(asked == null ? "" : String.join(",", asked));
          try (exchange) {
            reply.to(exchange);
          }
        });
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort();
    client = AnthropicOkHttpClient.builder().apiKey("none").baseUrl(url).build();
  }

  static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
  }

  /** Each piece is an event, named after its own type. */
  static void stream(HttpExchange exchange, String... pieces) throws IOException {
    exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
    exchange.sendResponseHeaders(200, 0);
    for (String piece : pieces) {
      String type = ObjectMappers.jsonMapper().readTree(piece).get("type").asText();
      exchange
          .getResponseBody()
          .write(("event: " + type + "\ndata: " + piece + "\n\n").getBytes(StandardCharsets.UTF_8));
      exchange.getResponseBody().flush();
    }
  }

  @Override
  public void close() {
    client.close();
    server.stop(0);
  }
}
