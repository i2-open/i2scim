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
 * The result limit of a list request on the Mongo backend.
 */
@QuarkusTest
@TestProfile(ResultLimitMongoTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class ResultLimitMongoTest extends AccessTestSupport {

    @Test
    public void a_listOverTheLimitIsRefused() throws Exception {
        testUtils.resetProvider(true);

        // ResultLimitMongoTestProfile: scim.query.max.resultsize is 3.
        createUser("\"userName\":\"u1\",\"userType\":\"temp\"");
        createUser("\"userName\":\"u2\",\"userType\":\"temp\"");
        createUser("\"userName\":\"u3\",\"userType\":\"temp\"");
        createUser("\"userName\":\"u4\",\"userType\":\"staff\"");

        Result res = get(url("/Users"), root());
        assertThat(res.status).as("list of 4 users").isEqualTo(HttpStatus.SC_BAD_REQUEST);
        assertThat(res.body.path("Resources").size()).as("resources returned").isEqualTo(0);
    }

    @Test
    public void b_listAtTheLimitIsReturned() throws Exception {
        Result res = get(url("/Users?filter=" + URLEncoder.encode("userType eq \"temp\"", StandardCharsets.UTF_8)
                + "&sortBy=userName"), root());
        assertThat(res.status).as("list of 3 users").isEqualTo(HttpStatus.SC_OK);
        assertThat(res.body.path("totalResults").asInt()).as("totalResults").isEqualTo(3);
        assertThat(res.body.path("Resources").findValuesAsText("userName")).as("users returned")
                .containsExactly("u1", "u2", "u3");
    }

    @Test
    public void c_listUnderTheLimitIsReturned() throws Exception {
        Result res = get(url("/Users?filter=" + URLEncoder.encode("userType eq \"staff\"", StandardCharsets.UTF_8)),
                root());
        assertThat(res.status).as("list of 1 user").isEqualTo(HttpStatus.SC_OK);
        assertThat(res.body.path("totalResults").asInt()).as("totalResults").isEqualTo(1);
        assertThat(res.body.path("Resources").findValuesAsText("userName")).as("users returned")
                .containsExactly("u4");
    }
}
