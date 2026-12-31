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

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PUT under an access rule that names the attributes an actor may modify. Subclasses bind a backend through their
 * {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractPutAttributeRuleTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";

    static String aliceUrl = null;

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);

        aliceUrl = createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD + "\","
                + "\"displayName\":\"Alice A\",\"title\":\"Engineer\",\"active\":true");
    }

    @Test
    public void b_putByLimitedUserWritesOnlyAllowedAttributes() throws Exception {
        // aciSecurityTest.json: a user may modify displayName, emails, nickName, addresses and phoneNumbers of self.
        Result res = put(aliceUrl, basic("alice", ALICE_PWD),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"alice\","
                        + "\"displayName\":\"Alice B\",\"title\":\"Engineer\",\"active\":false}");
        assertThat(res.status).as("alice replaces her own record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PUT").isEqualTo("Alice B");
        assertThat(stored.path("active").asBoolean(false)).as("active after PUT").isTrue();
    }

    @Test
    public void c_putByLimitedUserKeepsOmittedAttributes() throws Exception {
        Result res = put(aliceUrl, basic("alice", ALICE_PWD),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"alice\",\"displayName\":\"Alice C\"}");
        assertThat(res.status).as("alice replaces her own record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PUT").isEqualTo("Alice C");
        assertThat(stored.path("title").asText()).as("title after PUT").isEqualTo("Engineer");
        assertThat(stored.path("active").asBoolean(false)).as("active after PUT").isTrue();
    }

    @Test
    public void d_putByUnrestrictedActorWritesAllAttributes() throws Exception {
        // aciSecurityTest.json: role "root" may modify all attributes.
        Result res = put(aliceUrl, root(),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"alice\","
                        + "\"displayName\":\"Alice D\",\"title\":\"Manager\",\"active\":false}");
        assertThat(res.status).as("root replaces alice's record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PUT").isEqualTo("Alice D");
        assertThat(stored.path("title").asText()).as("title after PUT").isEqualTo("Manager");
        assertThat(stored.path("active").asBoolean(true)).as("active after PUT").isFalse();
    }
}
