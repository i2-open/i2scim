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
 * The receive stream when the issuer key value given in configuration cannot be read.
 */
@QuarkusTest
@TestProfile(StreamKeyValueProfile.class)
public class StreamKeyValueTest {

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    @Test
    public void unreadableKeyValueIsReportedAndTheStreamDoesNotStart() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();
        // Unsigned, so that only the unreadable key keeps it from being applied.
        MockSignalsServer.addUnsignedPollEvents(List.of(
                StreamTestSupport.createUserEvent("myissuer.io", "example.com", id, "key-value-" + id)));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 6))
                .as("user named by the event").isEqualTo(404);

        List<String> errors = Files.readAllLines(Path.of(logFile)).stream()
                .filter(line -> line.contains("ERROR") && line.contains("configuration error"))
                .toList();
        assertThat(errors).as("configuration error").hasSize(1);
        assertThat(errors.get(0)).contains("poll stream").contains("id=default")
                .contains("endpoint=http://localhost:8081/signals/poll")
                .contains("scim.signals.rcv.iss.jwksJson");
    }
}
