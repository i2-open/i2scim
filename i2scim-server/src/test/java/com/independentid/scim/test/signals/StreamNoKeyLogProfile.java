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

import com.independentid.scim.backend.memory.MemoryProvider;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.HashMap;
import java.util.Map;

/**
 * Memory backend with both streams pointed at the mock stream server and no stream key configured. The server log is
 * also written to a file so that tests can read what was logged at start-up.
 */
public class StreamNoKeyLogProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>();
        map.put("scim.prov.providerClass", MemoryProvider.class.getName());
        map.put("scim.root.dir", ".");
        map.put("scim.security.enable", "false");
        map.put("scim.event.enable", "true");
        map.put("scim.signals.enable", "true");
        map.put("scim.signals.test", "true");
        map.put("scim.signals.ssf.configFile", TestUtils.tempFile("SsfConfig", ".json"));
        map.put("quarkus.log.file.enable", "true");
        map.put("quarkus.log.file.path", TestUtils.tempFile("StreamLog", ".log"));
        return map;
    }

    @Override
    public String getConfigProfile() {
        return "StreamNoKeyLogProfile";
    }
}
