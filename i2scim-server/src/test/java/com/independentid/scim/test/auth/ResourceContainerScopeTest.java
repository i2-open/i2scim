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
 * A resource is reached only through its own resource container, on the memory backend.
 */
@QuarkusTest
@TestProfile(AttributeRuleMemoryTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class ResourceContainerScopeTest extends AccessTestSupport {

    static final String DANA_PWD = "SuperSecret-123";
    static final String GROUP_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:Group";

    @Test
    public void a_groupIdUnderUsersIsNotFound() throws Exception {
        testUtils.resetProvider(true);

        Result created = post(url("/Groups"), root(),
                "{\"schemas\":[\"" + GROUP_SCHEMA + "\"],\"displayName\":\"Tour Guides\"}");
        assertThat(created.status).as("create group").isEqualTo(HttpStatus.SC_CREATED);
        String id = created.body.path("id").asText();
        assertThat(id).as("group id").isNotEmpty();
        String asUser = url("/Users/" + id);

        assertThat(get(asUser, root()).status).as("GET").isEqualTo(HttpStatus.SC_NOT_FOUND);
        assertThat(put(asUser, root(),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"guides\",\"displayName\":\"Changed\"}").status)
                .as("PUT").isEqualTo(HttpStatus.SC_NOT_FOUND);
        assertThat(patch(asUser, root(),
                "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Changed\"}").status)
                .as("PATCH").isEqualTo(HttpStatus.SC_NOT_FOUND);
        assertThat(delete(asUser, root()).status).as("DELETE").isEqualTo(HttpStatus.SC_NOT_FOUND);

        JsonNode group = readAsRoot(url("/Groups/" + id));
        assertThat(group.path("displayName").asText()).as("group displayName").isEqualTo("Tour Guides");
        assertThat(group.has("userName")).as("group has a userName").isFalse();
    }

    @Test
    public void b_deleteOutsideTheRuleFilterIsNotFound() throws Exception {
        createUser("\"userName\":\"dana\",\"password\":\"" + DANA_PWD + "\",\"roles\":[{\"value\":\"cleaner\"}]");
        String staffUrl = createUser("\"userName\":\"sam\",\"userType\":\"staff\"");

        // aciAttributeRuleTest.json: a cleaner may delete users whose userType is temp.
        Result res = delete(staffUrl, basic("dana", DANA_PWD));
        assertThat(res.status).as("dana deletes a staff user").isEqualTo(HttpStatus.SC_NOT_FOUND);

        assertThat(readAsRoot(staffUrl).path("userName").asText()).as("staff user remains").isEqualTo("sam");
    }

    @Test
    public void c_deleteInsideTheRuleFilterSucceeds() throws Exception {
        String tempUrl = createUser("\"userName\":\"tina\",\"userType\":\"temp\"");

        Result res = delete(tempUrl, basic("dana", DANA_PWD));
        assertThat(res.status).as("dana deletes a temp user").isEqualTo(HttpStatus.SC_NO_CONTENT);

        assertThat(get(tempUrl, root()).status).as("temp user after delete").isEqualTo(HttpStatus.SC_NOT_FOUND);
    }
}
