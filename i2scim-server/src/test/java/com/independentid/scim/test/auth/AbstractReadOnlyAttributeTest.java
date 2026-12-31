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
 * Read-only attributes supplied by a client on create and PATCH. Subclasses bind a backend through their
 * {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractReadOnlyAttributeTest extends AccessTestSupport {

    static final String CLIENT_CREATED = "2001-02-03T04:05:06Z";

    static String carolUrl = null;

    @Test
    public void a_createWithCreationTimeStoresServerTime() throws Exception {
        testUtils.resetProvider(true);

        carolUrl = createUser("\"userName\":\"carol\",\"displayName\":\"Carol A\","
                + "\"meta\":{\"created\":\"" + CLIENT_CREATED + "\"}");

        JsonNode stored = readAsRoot(carolUrl);
        assertThat(stored.path("meta").path("created").asText()).as("meta.created after create")
                .isNotEmpty()
                .doesNotStartWith("2001");
    }

    @Test
    public void b_createWithIdStoresServerId() throws Exception {
        String daveUrl = createUser("\"id\":\"client-chosen-id\",\"userName\":\"dave\",\"displayName\":\"Dave A\"");

        assertThat(daveUrl).as("location of the created user").doesNotContain("client-chosen-id");
        JsonNode stored = readAsRoot(daveUrl);
        assertThat(stored.path("userName").asText()).as("userName after create").isEqualTo("dave");
        assertThat(stored.path("id").asText()).as("id after create")
                .isNotEmpty()
                .isNotEqualTo("client-chosen-id");
    }

    @Test
    public void c_patchByPathToReadOnlyAttributeIsRefused() throws Exception {
        JsonNode before = readAsRoot(carolUrl);

        Result res = patch(carolUrl, root(), "{\"op\":\"replace\",\"path\":\"id\",\"value\":\"another-id\"}");
        assertThat(res.status).as("PATCH of id by path").isEqualTo(HttpStatus.SC_BAD_REQUEST);
        assertThat(res.body.path("scimType").asText()).as("scimType of the refusal").isEqualTo("mutability");

        res = patch(carolUrl, root(),
                "{\"op\":\"add\",\"path\":\"groups\",\"value\":[{\"value\":\"g1\",\"display\":\"Admins\"}]}");
        assertThat(res.status).as("PATCH of groups by path").isEqualTo(HttpStatus.SC_BAD_REQUEST);
        assertThat(res.body.path("scimType").asText()).as("scimType of the refusal").isEqualTo("mutability");

        assertThat(readAsRoot(carolUrl)).as("record after the refused PATCH requests").isEqualTo(before);
    }

    @Test
    public void d_patchWithoutPathLeavesCreationTimeUnchanged() throws Exception {
        JsonNode before = readAsRoot(carolUrl);

        Result res = patch(carolUrl, root(),
                "{\"op\":\"replace\",\"value\":{\"displayName\":\"Carol D\","
                        + "\"meta\":{\"created\":\"" + CLIENT_CREATED + "\"}}}");
        assertThat(res.status).as("PATCH without a path").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(carolUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Carol D");
        assertThat(stored.path("meta").path("created").asText()).as("meta.created after PATCH")
                .isNotEmpty()
                .isEqualTo(before.path("meta").path("created").asText());
    }

    @Test
    public void e_createIgnoresReadOnlyValues() throws Exception {
        String erinUrl = createUser("\"userName\":\"erin\",\"displayName\":\"Erin A\","
                + "\"groups\":[{\"value\":\"client-group\",\"display\":\"Client Group\"}],"
                + "\"meta\":{\"revisions\":[{\"value\":\"client-revision\",\"date\":\"" + CLIENT_CREATED + "\"}]}");

        JsonNode stored = readAsRoot(erinUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after create").isEqualTo("Erin A");
        assertThat(stored.toString()).as("record after create")
                .doesNotContain("client-group")
                .doesNotContain("client-revision");
    }

    @Test
    public void f_patchWithoutPathIgnoresReadOnlyValues() throws Exception {
        Result res = patch(carolUrl, root(),
                "{\"op\":\"add\",\"value\":{\"displayName\":\"Carol F\","
                        + "\"groups\":[{\"value\":\"client-group\",\"display\":\"Client Group\"}]}}");
        assertThat(res.status).as("PATCH without a path").isEqualTo(HttpStatus.SC_OK);

        JsonNode stored = readAsRoot(carolUrl);
        assertThat(stored.path("displayName").asText()).as("displayName after PATCH").isEqualTo("Carol F");
        assertThat(stored.toString()).as("record after PATCH").doesNotContain("client-group");
    }

    @Test
    public void g_groupsShowsMembershipHeldByTheServer() throws Exception {
        String frankUrl = createUser("\"userName\":\"frank\",\"displayName\":\"Frank A\"");
        String frankId = frankUrl.substring(frankUrl.lastIndexOf('/') + 1);
        Result res = post(url("/Groups"), root(),
                "{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:Group\"],"
                        + "\"displayName\":\"Server Group\",\"members\":[{\"value\":\"" + frankId + "\"}]}");
        assertThat(res.status).as("create group").isEqualTo(HttpStatus.SC_CREATED);

        assertThat(readAsRoot(frankUrl).path("groups").toString()).as("groups of a member").contains("Server Group");
    }
}
