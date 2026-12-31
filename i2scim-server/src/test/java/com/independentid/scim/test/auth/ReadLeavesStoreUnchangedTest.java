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
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Memory backend: a read under a limited access rule leaves the stored resource as it was.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthMemoryTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class ReadLeavesStoreUnchangedTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";

    static String aliceUrl = null;
    static String bobUrl = null;

    @Test
    public void a_createUsers() throws Exception {
        testUtils.resetProvider(true);

        aliceUrl = createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD + "\","
                + "\"displayName\":\"Alice A\",\"userType\":\"Employee\"");
        bobUrl = createUser("\"userName\":\"bob\",\"displayName\":\"Bob B\",\"userType\":\"Contractor\"");
    }

    @Test
    public void b_readByLimitedUserLeavesResourceComplete() throws Exception {
        // aciSecurityTest.json: a user reads self without userType.
        Result own = get(aliceUrl, basic("alice", ALICE_PWD));
        assertThat(own.status).as("alice reads her own record").isEqualTo(HttpStatus.SC_OK);
        assertThat(own.body.has("userType")).as("userType is not returned to alice").isFalse();

        JsonNode asRoot = readAsRoot(aliceUrl);
        assertThat(asRoot.path("userType").asText()).as("userType read by root afterwards").isEqualTo("Employee");
    }

    @Test
    public void c_listByLimitedUserLeavesResourcesComplete() throws Exception {
        // aciSecurityTest.json: role "user" reads username, displayName, emails, name and phoneNumbers of Users.
        JsonNode bobBefore = readAsRoot(bobUrl);
        JsonNode aliceBefore = readAsRoot(aliceUrl);
        assertThat(bobBefore.path("userType").asText()).as("bob's userType as created").isEqualTo("Contractor");
        assertThat(bobBefore.path("displayName").asText()).as("bob's displayName as created").isEqualTo("Bob B");

        get(url("/Users"), basic("alice", ALICE_PWD));

        assertThat(readAsRoot(bobUrl)).as("bob read by root after the list").isEqualTo(bobBefore);
        assertThat(readAsRoot(aliceUrl)).as("alice read by root after the list").isEqualTo(aliceBefore);
        assertThat(get(aliceUrl, basic("alice", ALICE_PWD)).status)
                .as("alice still authenticates with her password after the list").isEqualTo(HttpStatus.SC_OK);
    }

    @Test
    public void d_listByLimitedUserCompletes() throws Exception {
        Result list = get(url("/Users"), basic("alice", ALICE_PWD));

        assertThat(list.status).as("alice lists Users").isEqualTo(HttpStatus.SC_OK);
        assertThat(list.body.path("Resources")).as("resources listed").hasSize(2);
        for (JsonNode res : list.body.path("Resources")) {
            assertThat(res.path("userName").asText()).as("userName is returned").isIn("alice", "bob");
            assertThat(res.has("userType")).as("userType is not returned").isFalse();
        }
    }
}
