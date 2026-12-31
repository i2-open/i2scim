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
 * PATCH under an access rule that names the attributes an actor may modify. Subclasses bind a backend through their
 * {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractPatchAttributeRuleTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";

    static final String ENTERPRISE_SCHEMA = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";

    static String aliceUrl = null;

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);

        aliceUrl = createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD + "\","
                + "\"displayName\":\"Alice A\",\"title\":\"Engineer\",\"active\":true,"
                + "\"emails\":[{\"type\":\"work\",\"value\":\"alice@example.com\"}],"
                + "\"ims\":[{\"type\":\"work\",\"value\":\"alice-im\"}]");
    }

    @Test
    public void b_patchWithoutPathWritesOnlyAllowedAttributes() throws Exception {
        // aciSecurityTest.json: a user may modify displayName, emails, nickName, addresses and phoneNumbers of self.
        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"value\":{\"active\":false,\"displayName\":\"Alice B\"}}");
        assertThat(res.status).as("alice patches her own record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Alice B");
        assertThat(stored.path("active").asBoolean(false)).as("active after PATCH").isTrue();
    }

    @Test
    public void c_patchWithEmptyPathWritesOnlyAllowedAttributes() throws Exception {
        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"\",\"value\":{\"active\":false,\"displayName\":\"Alice C\"}}");
        assertThat(res.status).as("alice patches her own record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Alice C");
        assertThat(stored.path("active").asBoolean(false)).as("active after PATCH").isTrue();
    }

    @Test
    public void d_patchWithoutPathLeavesExtensionAttributesNotAllowed() throws Exception {
        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"value\":{\"" + ENTERPRISE_SCHEMA + "\":{\"department\":\"Finance\"},"
                        + "\"displayName\":\"Alice D\"}}");
        assertThat(res.status).as("alice patches her own record").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Alice D");
        assertThat(stored.path(ENTERPRISE_SCHEMA).has("department")).as("department after PATCH").isFalse();
    }

    @Test
    public void e_patchByPathToAttributeNotAllowedIsRefused() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice E\"},"
                        + "{\"op\":\"replace\",\"path\":\"active\",\"value\":false}");
        assertThat(res.status).as("PATCH naming an attribute alice may not modify").isEqualTo(HttpStatus.SC_FORBIDDEN);

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void f_patchByFullPathToAttributeNotAllowedIsRefused() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"" + USER_SCHEMA + ":active\",\"value\":false}");
        assertThat(res.status).as("PATCH naming an attribute alice may not modify").isEqualTo(HttpStatus.SC_FORBIDDEN);

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void g_patchByValuePathToAttributeNotAllowedIsRefused() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"ims[type eq \\\"work\\\"].value\",\"value\":\"changed-im\"}");
        assertThat(res.status).as("PATCH naming an attribute alice may not modify").isEqualTo(HttpStatus.SC_FORBIDDEN);

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void h_patchByValuePathVariantToAttributeNotAllowedIsRefused() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        // The same path as the previous test, written without the separator after the value filter.
        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"ims[type eq \\\"work\\\"]value\",\"value\":\"changed-im\"}");
        assertThat(res.status).as("PATCH naming an attribute alice may not modify").isEqualTo(HttpStatus.SC_FORBIDDEN);

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void i_patchByFullPathAndValuePathToAllowedAttributesIsApplied() throws Exception {
        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"" + USER_SCHEMA + ":displayName\",\"value\":\"Alice I\"}");
        assertThat(res.status).as("PATCH of displayName by its full path").isEqualTo(HttpStatus.SC_OK);

        res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"emails[type eq \\\"work\\\"].value\",\"value\":\"alice.i@example.com\"}");
        assertThat(res.status).as("PATCH of an email value by value path").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(aliceUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Alice I");
        assertThat(stored.path("emails").path(0).path("value").asText()).as("email after PATCH")
                .isEqualTo("alice.i@example.com");
    }

    @Test
    public void j_patchByPathToUndefinedAttributeIsRefused() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        Result res = patch(aliceUrl, basic("alice", ALICE_PWD),
                "{\"op\":\"replace\",\"path\":\"shoeSize\",\"value\":\"9\"}");
        assertThat(res.status).as("PATCH with a path that names no attribute").isEqualTo(HttpStatus.SC_BAD_REQUEST);
        assertThat(res.body.path("scimType").asText()).as("scimType of the refusal").isEqualTo("invalidPath");

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void k_refusalStatusFollowsTheCaller() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);
        String operations = "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice K\"},"
                + "{\"op\":\"replace\",\"path\":\"active\",\"value\":false}";

        assertThat(patch(aliceUrl, null, operations).status).as("anonymous PATCH")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);

        Result res = patch(aliceUrl, basic("alice", ALICE_PWD), operations);
        assertThat(res.status).as("PATCH by alice").isEqualTo(HttpStatus.SC_FORBIDDEN);
        assertThat(res.body == null || !res.body.has("scimType")).as("refusal has no scimType").isTrue();

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH requests").isEqualTo(before);
    }

    @Test
    public void l_undefinedPathIsRefusedForEveryActor() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);

        Result res = patch(aliceUrl, root(), "{\"op\":\"replace\",\"path\":\"shoeSize\",\"value\":\"9\"}");
        assertThat(res.status).as("PATCH by root").isEqualTo(HttpStatus.SC_BAD_REQUEST);
        assertThat(res.body.path("scimType").asText()).as("scimType of the refusal").isEqualTo("invalidPath");

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void m_undefinedPathBesideValidOneChangesNothing() throws Exception {
        JsonNode before = readAsRoot(aliceUrl);
        String operations = "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice M\"},"
                + "{\"op\":\"replace\",\"path\":\"shoeSize\",\"value\":\"9\"}";

        for (String actor : new String[]{basic("alice", ALICE_PWD), root()}) {
            Result res = patch(aliceUrl, actor, operations);
            assertThat(res.status).as("PATCH with one undefined path").isEqualTo(HttpStatus.SC_BAD_REQUEST);
            assertThat(res.body.path("scimType").asText()).as("scimType of the refusal").isEqualTo("invalidPath");
        }

        assertThat(readAsRoot(aliceUrl)).as("record after the refused PATCH requests").isEqualTo(before);
    }
}
