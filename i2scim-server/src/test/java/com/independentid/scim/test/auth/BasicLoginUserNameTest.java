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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At HTTP Basic login the user name is one value, compared with the stored {@code userName}.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthMemoryTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class BasicLoginUserNameTest extends AccessTestSupport {

    static final String PASSWORD = "SuperSecret-123";

    // Unique per run, so the store does not have to be erased.
    static final String USER = "erin-" + UUID.randomUUID();

    static String userUrl = null;

    @Test
    public void a_userNameIsComparedAsOneValue() throws Exception {
        userUrl = createUser("\"userName\":\"" + USER + "\",\"password\":\"" + PASSWORD + "\"");

        for (String name : new String[]{
                USER + "\" or userName eq \"zzz",
                USER + "\" and userName pr or userName eq \"zzz",
                "\"" + USER + "\"",
                USER + "\"",
                USER + " (",
                "\""}) {
            assertThat(get(userUrl, basic(name, PASSWORD)).status).as("login as <" + name + ">")
                    .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        }
    }

    @Test
    public void b_ordinaryUserNameAuthenticates() throws Exception {
        assertThat(get(userUrl, basic(USER, PASSWORD)).status).as("login with the right password")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(get(userUrl, basic(USER, "x")).status).as("login with a wrong password")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }
}
