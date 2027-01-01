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

package com.independentid.scim.test.opa;

import com.independentid.scim.backend.memory.MemoryProvider;
import com.independentid.scim.filter.OpaSecurityFilter;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.HashMap;
import java.util.Map;

/**
 * Memory backend with security on, HTTP Basic and JWT authentication, and access decisions taken by the policy
 * endpoint, which is {@link PolicyStub}.
 */
public class PolicyStubTestProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> cmap = new HashMap<>(Map.of(
                "scim.prov.providerClass", MemoryProvider.class.getName(),

                "scim.security.enable", "true",
                "quarkus.http.auth.basic", "true",
                "scim.security.authen.basic", "true",
                "scim.security.acis", "classpath:/schema/aciSecurityTest.json",
                "scim.security.mode", OpaSecurityFilter.ACCESS_TYPE_OPA,

                "quarkus.http.test-port", "0",
                "quarkus.log.category.\"com.independentid.scim.test\".level", "INFO",

                "scim.event.enable", "false",
                "scim.root.dir", "." //enables local debug testing
        ));
        cmap.put("scim.opa.authz.url", PolicyStub.start());
        cmap.putAll(Map.of(
                "scim.security.authen.jwt", "true",
                "mp.jwt.verify.publickey.location", TestUtils.VALIDATE_KEY,
                "smallrye.jwt.always-check-authorization", "true",
                "mp.jwt.verify.issuer", TestUtils.TEST_ISSUER,
                "mp.jwt.verify.audience", TestUtils.TEST_AUDIENCE
        ));
        return cmap;
    }

    @Override
    public String getConfigProfile() {
        return "PolicyStubTestProfile";
    }
}
