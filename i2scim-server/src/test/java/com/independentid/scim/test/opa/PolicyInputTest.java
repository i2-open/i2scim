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

package com.independentid.scim.test.opa;

import com.fasterxml.jackson.databind.JsonNode;
import com.independentid.scim.serializer.JsonUtil;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.URL;
import java.util.Iterator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the server sends to the policy endpoint for a request made with a bearer token, with the endpoint played by
 * {@link PolicyStub}.
 */
@QuarkusTest
@TestProfile(PolicyStubTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class PolicyInputTest {

    @Inject
    TestUtils testUtils;

    @TestHTTPResource("/")
    URL baseUrl;

    /** Sends GET /Users with the bearer header and returns the policy query the stub received for it. */
    String policyQueryFor(String bearerHeader) throws Exception {
        PolicyStub.start();
        PolicyStub.answer(PolicyStub.ALLOW);
        PolicyStub.clearLastQuery();
        HttpGet get = new HttpGet(TestUtils.mapPathToReqUrl(baseUrl, "/Users"));
        get.addHeader(HttpHeaders.AUTHORIZATION, bearerHeader);
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            EntityUtils.consume(resp.getEntity());
            assertThat(resp.getCode()).as("GET /Users with a bearer token").isEqualTo(HttpStatus.SC_OK);
        }
        String query = PolicyStub.lastQuery();
        assertThat(query).as("policy query received by the stub").isNotNull();
        return query;
    }

    @Test
    public void a_policyQueryHasNoCredentials() throws Exception {
        String bearerHeader = testUtils.getAuthToken("admin", true);
        String rawToken = bearerHeader.substring("Bearer ".length());

        String query = policyQueryFor(bearerHeader);

        assertThat(query).as("policy query").doesNotContain(rawToken);
        JsonNode input = JsonUtil.getJsonTree(query).path("input");
        for (Iterator<String> names = input.path("http").path("headers").fieldNames(); names.hasNext(); )
            assertThat(names.next()).as("header name in the policy query").isNotEqualToIgnoringCase("Authorization");
        assertThat(input.path("auth").has("token")).as("token member in the policy query").isFalse();
    }

    @Test
    public void b_policyQueryKeepsIdentityAndRequest() throws Exception {
        // TestUtils.getAuthToken("admin", true): subject admin, scope "full manager", test issuer and audience.
        JsonNode input = JsonUtil.getJsonTree(policyQueryFor(testUtils.getAuthToken("admin", true))).path("input");

        JsonNode auth = input.path("auth");
        assertThat(auth.path("type").asText()).as("auth type").isEqualTo("JWT");
        assertThat(auth.path("sub").asText()).as("subject claim").isEqualTo("admin");
        assertThat(auth.path("iss").asText()).as("issuer claim").isEqualTo("test.i2scim.io");
        assertThat(auth.path("aud").toString()).as("audience claim").isEqualTo("[\"aud.test.i2scim.io\"]");
        assertThat(auth.path("roles").toString()).as("roles").contains("\"full\"").contains("\"manager\"");

        assertThat(input.path("path").asText()).as("path").isEqualTo("/Users");
        assertThat(input.path("operation").asText()).as("operation").isEqualTo("read");
    }

    @Test
    public void c_bulkOperationQueryHasNoCredentials() throws Exception {
        String bearerHeader = testUtils.getAuthToken("admin", true);
        String rawToken = bearerHeader.substring("Bearer ".length());

        PolicyStub.start();
        PolicyStub.answer(PolicyStub.ALLOW);
        PolicyStub.clearLastQuery();
        HttpPost post = new HttpPost(TestUtils.mapPathToReqUrl(baseUrl, "/Bulk"));
        post.addHeader(HttpHeaders.AUTHORIZATION, bearerHeader);
        post.setEntity(new StringEntity("{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:BulkRequest\"],"
                + "\"Operations\":[{\"method\":\"DELETE\",\"path\":\"/Users/none\"}]}",
                ContentType.create("application/scim+json")));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            EntityUtils.consume(resp.getEntity());
            assertThat(resp.getCode()).as("Bulk request with a bearer token").isEqualTo(HttpStatus.SC_OK);
        }
        String query = PolicyStub.lastQuery();
        assertThat(query).as("policy query received by the stub").isNotNull();

        assertThat(query).as("policy query").doesNotContain(rawToken);
        JsonNode input = JsonUtil.getJsonTree(query).path("input");
        for (Iterator<String> names = input.path("http").path("headers").fieldNames(); names.hasNext(); )
            assertThat(names.next()).as("header name in the policy query").isNotEqualToIgnoringCase("Authorization");
        assertThat(input.path("auth").has("token")).as("token member in the policy query").isFalse();

        // The query describes the operation as the same single request would be described.
        assertThat(input.path("http").path("method").asText()).as("method").isEqualTo("DELETE");
        assertThat(input.path("http").path("uri").asText()).as("uri").endsWith("/Users/none").doesNotContain("Bulk");
        assertThat(input.path("path").asText()).as("path").isEqualTo("/Users/none");
        assertThat(input.path("container").asText()).as("container").isEqualTo("Users");
        assertThat(input.path("id").asText()).as("id").isEqualTo("none");
        assertThat(input.path("operation").asText()).as("operation").isEqualTo("delete");
        assertThat(input.path("auth").path("sub").asText()).as("subject claim").isEqualTo("admin");
    }
}
