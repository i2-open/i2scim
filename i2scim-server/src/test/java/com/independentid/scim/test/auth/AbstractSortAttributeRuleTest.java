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

import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sorted search under an access rule that names the attributes an actor may search on. Subclasses bind a backend
 * through their {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractSortAttributeRuleTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";

    String search(String sortBy) throws Exception {
        return url("/Users?filter=" + URLEncoder.encode("userName eq \"alice\"", StandardCharsets.UTF_8)
                + "&sortBy=" + sortBy);
    }

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);

        createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD + "\",\"title\":\"Engineer\"");
    }

    @Test
    public void b_sortOnAttributeOutsideTheRuleIsRefused() throws Exception {
        // aciSecurityTest.json: role "user" may search /Users on username only.
        Result res = get(search("title"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice searches sorted by title").isEqualTo(HttpStatus.SC_FORBIDDEN);
    }

    @Test
    public void c_sortOnAllowedAttributeSucceeds() throws Exception {
        Result res = get(search("userName"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice searches sorted by userName").isEqualTo(HttpStatus.SC_OK);
        assertThat(res.body.path("totalResults").asInt()).as("matches").isEqualTo(1);
    }

    @Test
    public void d_listSortedOnAttributeOutsideTheRuleIsRefused() throws Exception {
        // No filter: the request runs under the read right, and the sort attribute is still checked for search.
        Result res = get(url("/Users?sortBy=title"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice lists sorted by title").isEqualTo(HttpStatus.SC_FORBIDDEN);
    }

    @Test
    public void e_listSortedOnAllowedAttributeSucceeds() throws Exception {
        Result res = get(url("/Users?sortBy=userName"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice lists sorted by userName").isEqualTo(HttpStatus.SC_OK);
    }
}
