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
 * Create under an access rule that names the attributes an actor may add. Subclasses bind a backend through their
 * {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractCreateAttributeRuleTest extends AccessTestSupport {

    static final String EMMA_PWD = "SuperSecret-123";

    @Test
    public void a_createEnroller() throws Exception {
        testUtils.resetProvider(true);

        createUser("\"userName\":\"emma\",\"password\":\"" + EMMA_PWD + "\",\"roles\":[{\"value\":\"enroller\"}]");
    }

    @Test
    public void b_createByLimitedActorStoresOnlyAllowedAttributes() throws Exception {
        // aciAttributeRuleTest.json: an enroller may add userName, displayName, name and emails.
        Result res = post(url("/Users"), basic("emma", EMMA_PWD),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"bob\","
                        + "\"displayName\":\"Bob B\",\"title\":\"Director\"}");
        assertThat(res.status).as("emma creates bob").isEqualTo(HttpStatus.SC_CREATED);

        JsonNode found = readAsRoot(url("/Users?filter=" + java.net.URLEncoder.encode("userName eq \"bob\"",
                java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(found.path("totalResults").asInt()).as("bob is stored").isEqualTo(1);
        JsonNode stored = found.path("Resources").get(0);
        assertThat(stored.path("displayName").asText()).as("displayName after create").isEqualTo("Bob B");
        assertThat(stored.has("title")).as("title stored by create").isFalse();
    }
}
