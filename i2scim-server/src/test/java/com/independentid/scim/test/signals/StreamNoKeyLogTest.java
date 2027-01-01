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

import com.fasterxml.jackson.databind.JsonNode;
import com.independentid.scim.test.events.MockSignalsServer;
import com.independentid.set.SecurityEventToken;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the server log says at start-up about streams that have no key configured.
 */
@QuarkusTest
@TestProfile(StreamNoKeyLogProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class StreamNoKeyLogTest {

    // In test mode the streams use the mock stream server at these addresses.
    static final String POLL_ENDPOINT = "http://localhost:8081/signals/poll";
    static final String PUSH_ENDPOINT = "http://localhost:8081/signals/events";

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    List<String> logLines(String containing) throws Exception {
        return Files.readAllLines(Paths.get(logFile)).stream()
                .filter(line -> line.contains(containing))
                .toList();
    }

    @Test
    public void a_pollStreamWithoutKeyIsReported() throws Exception {
        List<String> lines = logLines("received events are not verified");

        assertThat(lines).as("start-up notice for the poll stream").hasSize(1);
        assertThat(lines.get(0)).contains("WARN").contains("poll stream").contains(POLL_ENDPOINT);
    }

    @Test
    public void b_pushStreamWithoutKeyIsReported() throws Exception {
        List<String> lines = logLines("published events are unsigned");

        assertThat(lines).as("start-up notice for the push stream").hasSize(1);
        assertThat(lines.get(0)).contains("WARN").contains("push stream").contains(PUSH_ENDPOINT);
    }

    @Test
    public void c_eventsStillFlowWithoutKeys() throws Exception {
        MockSignalsServer.reset();

        // Received: an event offered by the stream server is applied.
        String id = UUID.randomUUID().toString();
        StreamTestSupport.offer(StreamTestSupport.createUserEvent("DEFAULT", null, id, "nokey-rcv-" + id));
        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 10))
                .as("user created by the received event").isEqualTo(200);

        // Published: a local change reaches the stream server.
        String userName = "nokey-pub-" + UUID.randomUUID();
        StreamTestSupport.Result res = StreamTestSupport.post("/Users", null,
                "{\"schemas\":[\"" + StreamTestSupport.USER_SCHEMA + "\"],\"userName\":\"" + userName + "\"}");
        assertThat(res.status).as("create user").isEqualTo(201);

        boolean published = false;
        for (int i = 0; i < 20 && !published; i++) {
            for (SecurityEventToken token : MockSignalsServer.getAllReceived()) {
                JsonNode event = token.GetEvents() == null ? null : token.GetEvents().get(StreamTestSupport.CREATE_FULL);
                if (event != null && userName.equals(event.path("data").path("userName").asText()))
                    published = true;
            }
            if (!published) Thread.sleep(500);
        }
        assertThat(published).as("create event received by the stream server").isTrue();
    }
}
