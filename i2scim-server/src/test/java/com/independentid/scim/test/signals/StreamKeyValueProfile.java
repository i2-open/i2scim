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

import com.independentid.scim.test.events.SignalsEventTestProfile;
import com.independentid.scim.test.misc.TestUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * The stream set-up of {@link SignalsEventTestProfile}, with a receive stream issuer key value that cannot be read. The
 * server log is also written to a file.
 */
public class StreamKeyValueProfile extends SignalsEventTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>(super.getConfigOverrides());
        map.put("scim.signals.rcv.iss.jwksJson", "{not a key set");
        map.put("quarkus.log.file.enable", "true");
        map.put("quarkus.log.file.path", TestUtils.tempFile("StreamLog", ".log"));
        return map;
    }

    @Override
    public String getConfigProfile() {
        return "StreamKeyValueProfile";
    }
}
