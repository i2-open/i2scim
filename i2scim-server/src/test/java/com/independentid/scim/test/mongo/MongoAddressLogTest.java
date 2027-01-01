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
package com.independentid.scim.test.mongo;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database address in the start-up log names the server only.
 */
@QuarkusTest
@TestProfile(MongoAddressLogTestProfile.class)
public class MongoAddressLogTest {

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    @Test
    public void addressIsLoggedWithoutPassword() throws Exception {
        List<String> lines = Files.readAllLines(Path.of(logFile));

        assertThat(lines).as("start-up line with the database address")
                .anyMatch(line -> line.contains("Creating MongoPendingPushStore") && line.contains("mongodb://"));
        assertThat(lines.stream().filter(line -> line.contains("Pw7d1fQ93x")).toList())
                .as("log lines with the database password").isEmpty();
    }
}
