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
 * Which paths answer a caller with no credentials when security is on: the health and metrics endpoints do, other
 * paths do not.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthMemoryTestProfile.class)
public class ManagementPathTest extends AccessTestSupport {

    @Test
    public void onlyManagementPathsAnswerWithoutCredentials() throws Exception {
        assertThat(get(url("/q-x"), null).status).as("GET /q-x without credentials")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);

        assertThat(get(url("/q/health"), null).status).as("GET /q/health without credentials")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(get(url("/q/health/live"), null).status).as("GET /q/health/live without credentials")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(get(url("/q/metrics"), null).status).as("GET /q/metrics without credentials")
                .isEqualTo(HttpStatus.SC_OK);
    }
}
