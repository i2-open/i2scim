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
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The receive stream when its issuer key cannot be fetched within the retry limit.
 */
@QuarkusTest
@TestProfile(StreamKeyRetryLimitProfile.class)
public class StreamKeyRetryLimitTest {

    @ConfigProperty(name = "scim.signals.rcv.iss.jwksUrl")
    String keyUrl;

    @ConfigProperty(name = "scim.signals.rcv.iss.jwksJson")
    String keySet;

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    @Test
    public void streamIsDisabledAfterTheRetryLimit() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();
        MockSignalsServer.addPollEvents(List.of(
                StreamTestSupport.createUserEvent("myissuer.io", "example.com", id, "key-limit-" + id)));

        List<String> errors = List.of();
        for (int i = 0; i < 30 && errors.isEmpty(); i++) {
            Thread.sleep(500);
            try (var lines = Files.lines(Path.of(logFile))) {
                errors = lines.filter(line -> line.contains("ERROR") && line.contains("poll stream")
                        && line.contains("id=default")
                        && line.contains("endpoint=http://localhost:8081/signals/poll")).toList();
            }
        }
        assertThat(errors).as("error naming the stream").hasSize(1);

        // The stream stays off, even when the key could be fetched again.
        HttpServer keyServer = StreamKeyFetchTest.startKeyServer(keyUrl, keySet);
        try {
            assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 5))
                    .as("user named by the event").isEqualTo(404);
        } finally {
            keyServer.stop(0);
        }
    }
}
