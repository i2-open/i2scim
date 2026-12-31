/*
 * Copyright 2026.  Independent Identity Incorporated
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

package com.independentid.scim.test.opa;

import com.independentid.scim.serializer.JsonUtil;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * A stand-in policy endpoint on the JDK HTTP server. It answers every policy query with the answer the test has set and
 * keeps the last query it received.
 * <p>
 * The test profile and the test class are loaded by different class loaders, so the stub keeps its state in the JVM
 * system properties rather than in static fields.
 */
public final class PolicyStub {

    /** Policy answer that allows the request and returns one rule granting every right to any actor. */
    public static final String ALLOW = "{\"result\":{\"authz\":{\"allow\":true,\"rules\":[{\"path\":\"/\","
            + "\"name\":\"Stub rule: any actor has all rights\",\"targetAttrs\":\"*\","
            + "\"rights\":\"add, modify, delete, read, search, compare\",\"actors\":[\"any\"]}]}}}";

    /** Policy answer that refuses the request. */
    public static final String DENY = "{\"result\":{\"authz\":{\"allow\":false}}}";

    /** Set with {@link #answer(String)}: the stub refuses a query for a delete and allows any other. */
    public static final String DENY_DELETES = "deny-deletes";

    /** Set with {@link #answer(String)}: the stub answers any query with status 503. */
    public static final String UNAVAILABLE = "unavailable";

    private static final String KEY_SERVER = "i2scim.test.policystub.server";
    private static final String KEY_PORT = "i2scim.test.policystub.port";
    private static final String KEY_ANSWER = "i2scim.test.policystub.answer";
    private static final String KEY_QUERY = "i2scim.test.policystub.query";

    private PolicyStub() {
    }

    /** Starts the stub if it is not running and returns the URL the server under test is configured with. */
    public static String start() {
        synchronized (System.getProperties()) {
            HttpServer server = (HttpServer) System.getProperties().get(KEY_SERVER);
            if (server == null) {
                try {
                    server = bind(Integer.getInteger(KEY_PORT, 0));
                } catch (IOException e) {
                    throw new IllegalStateException("Policy stub could not start", e);
                }
                System.getProperties().put(KEY_SERVER, server);
                System.setProperty(KEY_PORT, Integer.toString(server.getAddress().getPort()));
            }
            return "http://localhost:" + server.getAddress().getPort() + "/v1/data/i2scim";
        }
    }

    /** Stops the stub; the port then refuses connections until {@link #start()} is called again. */
    public static void stop() {
        synchronized (System.getProperties()) {
            HttpServer server = (HttpServer) System.getProperties().remove(KEY_SERVER);
            if (server != null)
                server.stop(0);
        }
    }

    public static void answer(String policyAnswer) {
        System.setProperty(KEY_ANSWER, policyAnswer);
    }

    /** The body of the last policy query received, or null. */
    public static String lastQuery() {
        return System.getProperty(KEY_QUERY);
    }

    public static void clearLastQuery() {
        System.clearProperty(KEY_QUERY);
    }

    private static HttpServer bind(int onPort) throws IOException {
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), onPort), 0);
        srv.createContext("/", exchange -> {
            String query = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            System.setProperty(KEY_QUERY, query);
            String answer = System.getProperty(KEY_ANSWER, ALLOW);
            if (answer.equals(DENY_DELETES))
                answer = JsonUtil.getJsonTree(query).path("input").path("operation").asText().equals("delete")
                        ? DENY : ALLOW;
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.equals(UNAVAILABLE) ? 503 : 200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        srv.start();
        return srv;
    }
}
