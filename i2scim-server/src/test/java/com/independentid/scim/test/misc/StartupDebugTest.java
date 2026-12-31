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
package com.independentid.scim.test.misc;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the server writes to its data directory at start-up when debug logging is on.
 */
@QuarkusTest
@TestProfile(StartupDebugTestProfile.class)
public class StartupDebugTest {

    @ConfigProperty(name = "scim.root.dir")
    String rootDir;

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFile;

    @Test
    public void configurationStaysOutOfTheDataDirectory() throws Exception {
        // The log file opens after the configuration is loaded: this is a later debug line.
        assertThat(Files.readString(Path.of(logFile))).as("debug logging is on")
                .contains("Pool Manager initializing with");

        List<Path> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of(rootDir))) {
            for (Path file : files.filter(Files::isRegularFile).toList())
                if (new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains("scim.prov.providerClass"))
                    found.add(file);
        }
        assertThat(found).as("files with configuration values in the data directory").isEmpty();
    }
}
