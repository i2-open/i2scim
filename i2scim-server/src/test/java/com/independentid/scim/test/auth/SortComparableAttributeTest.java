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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sorting follows the search right, not the read right: an attribute an actor may compare but not read may be sorted
 * on, and an attribute it may read but not compare may not.
 */
@QuarkusTest
@TestProfile(SortRuleMemoryTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class SortComparableAttributeTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);

        createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD
                + "\",\"title\":\"Engineer\",\"displayName\":\"Alice\"");
    }

    @Test
    public void b_listSortedOnComparableAttributeThatIsNotReadableSucceeds() throws Exception {
        // aciSortRuleTest.json: role "user" may search /Users on username and title, and read username and displayName.
        Result res = get(url("/Users?sortBy=title"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice lists sorted by title").isEqualTo(HttpStatus.SC_OK);
        assertThat(res.body.toString()).as("title is not returned").doesNotContain("Engineer");
    }

    @Test
    public void c_searchSortedOnComparableAttributeThatIsNotReadableSucceeds() throws Exception {
        Result res = get(url("/Users?filter=" + URLEncoder.encode("userName eq \"alice\"", StandardCharsets.UTF_8)
                + "&sortBy=title"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice searches sorted by title").isEqualTo(HttpStatus.SC_OK);
        assertThat(res.body.path("totalResults").asInt()).as("matches").isEqualTo(1);
        assertThat(res.body.toString()).as("title is not returned").doesNotContain("Engineer");
    }

    @Test
    public void d_listSortedOnReadableAttributeThatIsNotComparableIsRefused() throws Exception {
        Result res = get(url("/Users?sortBy=displayName"), basic("alice", ALICE_PWD));
        assertThat(res.status).as("alice lists sorted by displayName").isEqualTo(HttpStatus.SC_FORBIDDEN);
    }
}
