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

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the server log says at start-up about streams that have their keys.
 */
@QuarkusTest
@TestProfile(StreamKeyLogProfile.class)
public class StreamKeyLogTest {

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    @Test
    public void streamsWithKeysAreNotReported() throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(logFile));

        assertThat(lines).as("the log has the stream handler start-up")
                .anyMatch(line -> line.contains("Signals Event Handler STARTING"));
        assertThat(lines).as("no notice for the poll stream")
                .noneMatch(line -> line.contains("received events are not verified"));
        assertThat(lines).as("no notice for the push stream")
                .noneMatch(line -> line.contains("published events are unsigned"));
    }
}
