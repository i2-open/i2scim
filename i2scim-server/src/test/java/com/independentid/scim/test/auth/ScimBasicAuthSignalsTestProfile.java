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
package com.independentid.scim.test.auth;

import com.independentid.scim.test.events.RiscEventTestProfile;

import java.util.HashMap;
import java.util.Map;

/**
 * Memory backend with security, HTTP Basic authentication and event publishing to the mock stream server enabled.
 */
public class ScimBasicAuthSignalsTestProfile extends RiscEventTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>(super.getConfigOverrides());
        map.put("scim.security.enable", "true");
        map.put("quarkus.http.auth.basic", "true");
        map.put("scim.security.authen.basic", "true");
        map.put("scim.security.acis", "classpath:/schema/aciSecurityTest.json");
        return map;
    }

    @Override
    public String getConfigProfile() {
        return "ScimBasicAuthSignalsTestProfile";
    }
}
