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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.jwcarman.varve.Customizer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.eventstream.HeaderValue;
import software.amazon.awssdk.eventstream.Message;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Answers on a real socket, and remembers what it was sent. */
final class FakeBedrock implements AutoCloseable {

  static final StaticCredentialsProvider NOBODY =
      StaticCredentialsProvider.create(AwsBasicCredentials.create("nobody", "nothing"));

  private static final JsonMapper MAPPER = new JsonMapper();

  @FunctionalInterface
  interface Reply {
    void to(HttpExchange exchange) throws IOException;
  }

  final List<JsonNode> received = new CopyOnWriteArrayList<>();
  final List<String> paths = new CopyOnWriteArrayList<>();
  final List<String> authorizations = new CopyOnWriteArrayList<>();
  private final List<BedrockProvider> providers = new CopyOnWriteArrayList<>();
  final String url;
  private final HttpServer server;

  FakeBedrock(Reply reply) throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext(
        "/",
        exchange -> {
          received.add(MAPPER.readTree(exchange.getRequestBody().readAllBytes()));
          paths.add(exchange.getRequestURI().toString());
          authorizations.add(
              String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
          try (exchange) {
            reply.to(exchange);
          }
        });
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** One that asks here, and is closed along with this. */
  BedrockProvider provider() {
    return provider(_ -> {});
  }

  /** One that asks here, and has something more to say. */
  BedrockProvider provider(Customizer<BedrockProviderConfig> more) {
    var provider = BedrockProvider.of(List.of(this::reach, more));
    providers.add(provider);
    return provider;
  }

  void reach(BedrockProviderConfig config) {
    config.region("us-east-1").credentials(NOBODY).baseUrl(url);
  }

  static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    exchange.getResponseBody().write(bytes);
  }

  static void fail(HttpExchange exchange, int status, String type) throws IOException {
    exchange.getResponseHeaders().add("x-amzn-ErrorType", type);
    respond(exchange, status, "{\"message\":\"why\"}");
  }

  /** Each is a name and a body. A name that ends in Exception is one. */
  static void stream(HttpExchange exchange, String... events) throws IOException {
    exchange.getResponseHeaders().add("Content-Type", "application/vnd.amazon.eventstream");
    exchange.sendResponseHeaders(200, 0);
    for (int i = 0; i < events.length; i += 2) {
      send(exchange, events[i], events[i + 1]);
    }
  }

  static void send(HttpExchange exchange, String name, String body) throws IOException {
    boolean exception = name.endsWith("Exception");
    Map<String, HeaderValue> headers = new LinkedHashMap<>();
    headers.put(":message-type", HeaderValue.fromString(exception ? "exception" : "event"));
    headers.put(exception ? ":exception-type" : ":event-type", HeaderValue.fromString(name));
    headers.put(":content-type", HeaderValue.fromString("application/json"));
    var bytes = new Message(headers, body.getBytes(StandardCharsets.UTF_8)).toByteBuffer();
    exchange.getResponseBody().write(bytes.array(), bytes.position(), bytes.remaining());
    exchange.getResponseBody().flush();
  }

  @Override
  public void close() {
    server.stop(0);
    // Amazon's client takes two seconds.
    providers.forEach(it -> Thread.startVirtualThread(it::close));
  }
}
