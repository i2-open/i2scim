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

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Credentials the server cannot use are an authentication failure, also on a resource that anyone may read.
 */
@QuarkusTest
@TestProfile(BearerSettingOnTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class UnusableCredentialsTest extends AccessTestSupport {

    @Test
    public void a_shortAuthorizationHeader() throws Exception {
        // aciSecurityTest.json: /Schemas needs an authenticated caller, /ServiceProviderConfig is open to any.
        for (String path : new String[]{"/Schemas", "/ServiceProviderConfig"})
            for (String header : new String[]{"B", "Basic", "Bearer"})
                assertThat(get(url(path), header).status).as("GET " + path + " with Authorization <" + header + ">")
                        .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    public void b_bearerWithoutScope() throws Exception {
        String header = testUtils.getBearerWithClaims("jsmith", Map.of());

        assertThat(get(url("/Schemas"), header).status).as("GET /Schemas, token with no scope claim")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    public void c_bearerWithScopeThatIsNotAString() throws Exception {
        String header = testUtils.getBearerWithClaims("jsmith", Map.of("scope", List.of("user", "manager")));

        assertThat(get(url("/Schemas"), header).status).as("GET /Schemas, token with a list as scope claim")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }
}
