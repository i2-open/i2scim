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
import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.serializer.JsonUtil;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requests to a server whose access decisions come from the policy endpoint, with the endpoint played by
 * {@link PolicyStub}. Every request goes through the server's HTTP interface.
 */
@QuarkusTest
@TestProfile(PolicyStubTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class PolicyDecisionTest {

    static final ContentType SCIM_JSON = ContentType.create("application/scim+json");
    static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";

    /**
     * Makes the user names of this run unique. The store is not erased here: erasing the memory store's directory also
     * removes the test signing keys kept in it, which the other test class on this profile needs.
     */
    static final String RUN = Long.toString(System.nanoTime());

    @Inject
    ConfigMgr cmgr;

    @TestHTTPResource("/")
    URL baseUrl;

    @AfterEach
    public void restoreStub() {
        PolicyStub.start();
        PolicyStub.answer(PolicyStub.ALLOW);
    }

    String root() {
        return "Basic " + Base64.getEncoder().encodeToString(
                (cmgr.getRootUser() + ":" + cmgr.getRootPassword()).getBytes(StandardCharsets.UTF_8));
    }

    String url(String path) throws Exception {
        return TestUtils.mapPathToReqUrl(baseUrl, path);
    }

    int status(HttpUriRequestBase req, String authHeader) throws Exception {
        if (authHeader != null)
            req.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
        try (CloseableHttpResponse resp = TestUtils.executeRequest(req)) {
            EntityUtils.consume(resp.getEntity());
            return resp.getCode();
        }
    }

    int createUser(String userName, String authHeader) throws Exception {
        HttpPost post = new HttpPost(url("/Users"));
        post.setEntity(new StringEntity(
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"" + userName + "\"}", SCIM_JSON));
        return status(post, authHeader);
    }

    /** Counts the users with this userName, read as root with the stub allowing the read. */
    int storedCount(String userName) throws Exception {
        PolicyStub.answer(PolicyStub.ALLOW);
        HttpGet get = new HttpGet(url("/Users?filter="
                + URLEncoder.encode("userName eq \"" + userName + "\"", StandardCharsets.UTF_8)));
        get.addHeader(HttpHeaders.AUTHORIZATION, root());
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            assertThat(resp.getCode()).as("root searches for " + userName).isEqualTo(HttpStatus.SC_OK);
            JsonNode body = JsonUtil.getJsonTree(EntityUtils.toString(resp.getEntity()));
            return body.path("totalResults").asInt();
        }
    }

    @Test
    public void a_refusedCreateStopsWithCallerStatus() throws Exception {
        String known = "opa.known." + RUN;
        String anon = "opa.anon." + RUN;

        PolicyStub.answer(PolicyStub.DENY);
        assertThat(createUser(known, root())).as("refused create, authenticated caller")
                .isEqualTo(HttpStatus.SC_FORBIDDEN);
        assertThat(createUser(anon, null)).as("refused create, anonymous caller")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);

        assertThat(storedCount(known)).as("users stored by the refused authenticated create").isEqualTo(0);
        assertThat(storedCount(anon)).as("users stored by the refused anonymous create").isEqualTo(0);
    }

    @Test
    public void b_createStopsWhenPolicyEndpointIsDown() throws Exception {
        PolicyStub.stop();
        String down = "opa.down." + RUN;
        assertThat(createUser(down, root())).as("create while the policy endpoint is down")
                .isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR);

        PolicyStub.start();
        assertThat(storedCount(down)).as("users stored while the policy endpoint was down").isEqualTo(0);
    }


    static String bulkRequest(int failOnErrors, String... operations) {
        return "{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:BulkRequest\"],"
                + "\"failOnErrors\":" + failOnErrors + ",\"Operations\":[" + String.join(",", operations) + "]}";
    }

    static String bulkCreate(String userName) {
        return "{\"method\":\"POST\",\"path\":\"/Users\",\"bulkId\":\"" + userName + "\",\"data\":{\"schemas\":[\""
                + USER_SCHEMA + "\"],\"userName\":\"" + userName + "\"}}";
    }

    /** Sends a Bulk request as root and returns the entries of its response. */
    JsonNode bulkEntries(String bulkRequest) throws Exception {
        return bulkEntries(bulkRequest, root());
    }

    JsonNode bulkEntries(String bulkRequest, String authHeader) throws Exception {
        HttpPost post = new HttpPost(url("/Bulk"));
        post.setEntity(new StringEntity(bulkRequest, SCIM_JSON));
        if (authHeader != null)
            post.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            assertThat(resp.getCode()).as("Bulk request").isEqualTo(HttpStatus.SC_OK);
            return JsonUtil.getJsonTree(EntityUtils.toString(resp.getEntity())).path("Operations");
        }
    }

    @Test
    public void c_allowedBulkOperationRuns() throws Exception {
        String user = "opa.bulk." + RUN;

        PolicyStub.answer(PolicyStub.ALLOW);
        JsonNode entries = bulkEntries(bulkRequest(0, bulkCreate(user)));

        assertThat(entries.size()).as("entries").isEqualTo(1);
        assertThat(entries.path(0).path("status").asText()).as("status of the create").isEqualTo("201");
        assertThat(storedCount(user)).as("users stored by the Bulk create").isEqualTo(1);
    }

    static String bulkDelete(String path) {
        return "{\"method\":\"DELETE\",\"path\":\"" + path + "\"}";
    }

    /** Creates a user with the stub allowing it and returns its path, e.g. /Users/abc. */
    String createdUserPath(String userName) throws Exception {
        PolicyStub.answer(PolicyStub.ALLOW);
        String location = bulkEntries(bulkRequest(0, bulkCreate(userName))).path(0).path("location").asText();
        assertThat(location).as("location of " + userName).contains("/Users/");
        return location.substring(location.indexOf("/Users/"));
    }

    @Test
    public void d_policyAnswersApplyToTheirOwnOperation() throws Exception {
        String kept = "opa.kept." + RUN;
        String added = "opa.added." + RUN;
        String keptPath = createdUserPath(kept);

        PolicyStub.answer(PolicyStub.DENY_DELETES);
        JsonNode entries = bulkEntries(bulkRequest(0, bulkCreate(added), bulkDelete(keptPath)));

        assertThat(entries.size()).as("entries").isEqualTo(2);
        assertThat(entries.path(0).path("status").asText()).as("status of the create").isEqualTo("201");
        assertThat(entries.path(1).path("status").asText()).as("status of the delete").isEqualTo("403");
        assertThat(storedCount(added)).as("users stored by the allowed create").isEqualTo(1);
        assertThat(storedCount(kept)).as("users left by the refused delete").isEqualTo(1);
    }

    @Test
    public void e_errorLimitCountsPolicyRefusals() throws Exception {
        String kept = "opa.limit.kept." + RUN;
        String added = "opa.limit.added." + RUN;
        String keptPath = createdUserPath(kept);

        PolicyStub.answer(PolicyStub.DENY_DELETES);
        JsonNode entries = bulkEntries(bulkRequest(1, bulkCreate(added), bulkDelete(keptPath)));

        assertThat(entries.size()).as("entries").isEqualTo(1);
        assertThat(entries.path(0).path("method").asText()).as("reported operation").isEqualTo("DELETE");
        assertThat(entries.path(0).path("status").asText()).as("status of the delete").isEqualTo("403");
        assertThat(storedCount(added)).as("users stored by the create that did not run").isEqualTo(0);
        assertThat(storedCount(kept)).as("users left by the refused delete").isEqualTo(1);
    }

    @Test
    public void f_bulkStopsWhenPolicyEndpointIsDown() throws Exception {
        String down = "opa.bulk.down." + RUN;

        PolicyStub.stop();
        HttpPost post = new HttpPost(url("/Bulk"));
        post.setEntity(new StringEntity(bulkRequest(0, bulkCreate(down)), SCIM_JSON));
        assertThat(status(post, root())).as("Bulk request while the policy endpoint is down")
                .isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR);

        PolicyStub.start();
        assertThat(storedCount(down)).as("users stored while the policy endpoint was down").isEqualTo(0);
    }

    @Test
    public void g_requestStopsWhenPolicyEndpointAnswersWithError() throws Exception {
        String known = "opa.error." + RUN;
        String anon = "opa.error.anon." + RUN;

        PolicyStub.answer(PolicyStub.UNAVAILABLE);
        assertThat(createUser(known, root())).as("create, authenticated caller")
                .isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR);
        assertThat(createUser(anon, null)).as("create, anonymous caller")
                .isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR);

        assertThat(storedCount(known)).as("users stored by the authenticated create").isEqualTo(0);
        assertThat(storedCount(anon)).as("users stored by the anonymous create").isEqualTo(0);
    }

    @Test
    public void h_bulkStopsWhenPolicyEndpointAnswersWithError() throws Exception {
        String user = "opa.bulk.error." + RUN;

        PolicyStub.answer(PolicyStub.UNAVAILABLE);
        HttpPost post = new HttpPost(url("/Bulk"));
        post.setEntity(new StringEntity(bulkRequest(0, bulkCreate(user)), SCIM_JSON));
        assertThat(status(post, root())).as("Bulk request").isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR);

        assertThat(storedCount(user)).as("users stored by the Bulk create").isEqualTo(0);
    }

    @Test
    public void i_anonymousBulkOperationIsRefusedAsUnauthorized() throws Exception {
        String kept = "opa.anon.kept." + RUN;
        String added = "opa.anon.added." + RUN;
        String keptPath = createdUserPath(kept);

        PolicyStub.answer(PolicyStub.DENY_DELETES);
        JsonNode entries = bulkEntries(bulkRequest(0, bulkCreate(added), bulkDelete(keptPath)), null);

        assertThat(entries.size()).as("entries").isEqualTo(2);
        assertThat(entries.path(0).path("status").asText()).as("status of the create").isEqualTo("201");
        assertThat(entries.path(1).path("status").asText()).as("status of the delete").isEqualTo("401");
        assertThat(storedCount(kept)).as("users left by the refused delete").isEqualTo(1);
    }
}
