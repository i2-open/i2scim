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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With {@code scim.security.authen.jwt=false} the server does not accept bearer tokens.
 */
@QuarkusTest
@TestProfile(BearerSettingOffTestProfile.class)
public class BearerSettingOffTest extends AccessTestSupport {

    @Test
    public void bearerTokenIsNotAccepted() throws Exception {
        assertThat(get(url("/Schemas"), testUtils.getAuthToken("admin", true)).status)
                .as("GET /Schemas with a valid token while JWT is off")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        assertThat(get(url("/Schemas"), root()).status)
                .as("GET /Schemas with HTTP Basic while JWT is off")
                .isEqualTo(HttpStatus.SC_OK);
    }
}
