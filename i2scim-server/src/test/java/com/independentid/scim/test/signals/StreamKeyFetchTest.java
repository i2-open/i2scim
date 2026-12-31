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
package com.independentid.scim.test.signals;

import com.independentid.scim.test.events.MockSignalsServer;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Received events while the issuer key configured for the receive stream has not been fetched yet.
 */
@QuarkusTest
@TestProfile(StreamKeyFetchProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class StreamKeyFetchTest {

    @ConfigProperty(name = "scim.signals.rcv.iss.jwksUrl")
    String keyUrl;

    @ConfigProperty(name = "scim.signals.rcv.iss.jwksJson")
    String keySet;

    @Test
    public void a_eventIsHeldWhileTheKeyIsMissing() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();

        // Unsigned, so that only the missing key keeps it from being applied.
        MockSignalsServer.addUnsignedPollEvents(List.of(
                StreamTestSupport.createUserEvent("myissuer.io", "example.com", id, "key-hold-" + id)));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 6))
                .as("user named by the event").isEqualTo(404);
    }

    @Test
    public void b_heldEventIsCheckedAndAppliedOnceTheKeyIsFetched() throws Exception {
        MockSignalsServer.reset();
        String signedId = UUID.randomUUID().toString();
        String unsignedId = UUID.randomUUID().toString();
        MockSignalsServer.addPollEvents(List.of(
                StreamTestSupport.createUserEvent("myissuer.io", "example.com", signedId, "key-ok-" + signedId)));
        MockSignalsServer.addUnsignedPollEvents(List.of(
                StreamTestSupport.createUserEvent("myissuer.io", "example.com", unsignedId, "key-none-" + unsignedId)));
        assertThat(StreamTestSupport.waitForStatus("/Users/" + signedId, 200, 2))
                .as("signed event before the key is fetched").isEqualTo(404);

        HttpServer keyServer = startKeyServer(keyUrl, keySet);
        try {
            assertThat(StreamTestSupport.waitForStatus("/Users/" + signedId, 200, 15))
                    .as("signed event once the key is fetched").isEqualTo(200);
            assertThat(StreamTestSupport.waitForStatus("/Users/" + unsignedId, 200, 3))
                    .as("unsigned event once the key is fetched").isEqualTo(404);
        } finally {
            keyServer.stop(0);
        }
    }

    /** Serves the public key that matches the mock stream server's signing key, at the configured address. */
    static HttpServer startKeyServer(String keyUrl, String keySet) throws Exception {
        URI address = URI.create(keyUrl);
        HttpServer server = HttpServer.create(new InetSocketAddress(address.getHost(), address.getPort()), 0);
        server.createContext(address.getPath(), exchange -> {
            byte[] body = keySet.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }
}
