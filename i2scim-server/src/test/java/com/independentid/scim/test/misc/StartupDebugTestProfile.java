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

import com.independentid.scim.backend.memory.MemoryProvider;
import io.quarkus.test.junit.QuarkusTestProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Memory backend with debug logging on, a log file and an empty data directory of its own.
 */
public class StartupDebugTestProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>();
        map.put("scim.prov.providerClass", MemoryProvider.class.getName());
        map.put("scim.security.enable", "false");
        map.put("scim.event.enable", "false");
        map.put("quarkus.log.category.\"com.independentid.scim\".level", "DEBUG");
        map.put("quarkus.log.file.enable", "true");
        map.put("quarkus.log.file.level", "DEBUG");
        try {
            Path root = Files.createTempDirectory("StartupDebug");
            Path log = Files.createTempFile("StartupDebug", ".log");
            log.toFile().deleteOnExit();
            map.put("scim.root.dir", root.toString());
            map.put("quarkus.log.file.path", log.toString());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return map;
    }

    @Override
    public String getConfigProfile() {
        return "StartupDebugTestProfile";
    }
}
