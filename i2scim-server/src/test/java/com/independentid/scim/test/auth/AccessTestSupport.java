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
import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.serializer.JsonUtil;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.http.TestHTTPResource;
import jakarta.inject.Inject;
import org.apache.hc.client5.http.classic.methods.HttpDelete;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPatch;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpPut;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP helpers for tests of the access rules in {@code aciSecurityTest.json}, run with security on and HTTP Basic
 * authentication. Every request goes through the server's HTTP interface with a real identity.
 */
public abstract class AccessTestSupport {

    static final ContentType SCIM_JSON = ContentType.create("application/scim+json");
    static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";
    static final String PATCH_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:PatchOp";

    /** An HTTP status with the parsed JSON body (null when the response had none). */
    static class Result {
        final int status;
        final JsonNode body;

        Result(int status, JsonNode body) {
            this.status = status;
            this.body = body;
        }
    }

    @Inject
    ConfigMgr cmgr;

    @Inject
    TestUtils testUtils;

    @TestHTTPResource("/")
    URL baseUrl;

    static String basic(String user, String pwd) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + pwd).getBytes(StandardCharsets.UTF_8));
    }

    String root() {
        return basic(cmgr.getRootUser(), cmgr.getRootPassword());
    }

    String url(String path) throws Exception {
        return TestUtils.mapPathToReqUrl(baseUrl, path);
    }

    private Result send(HttpUriRequestBase req, String authHeader, String body) throws Exception {
        if (authHeader != null)
            req.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
        if (body != null)
            req.setEntity(new StringEntity(body, SCIM_JSON));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(req)) {
            String text = resp.getEntity() == null ? "" : EntityUtils.toString(resp.getEntity());
            JsonNode node = null;
            if (!text.isBlank()) {
                try {
                    node = JsonUtil.getJsonTree(text);
                } catch (Exception e) {
                    // The body is not JSON (a container error page, for example): leave it null.
                }
            }
            return new Result(resp.getCode(), node);
        }
    }

    Result get(String url, String authHeader) throws Exception {
        return send(new HttpGet(url), authHeader, null);
    }

    Result delete(String url, String authHeader) throws Exception {
        return send(new HttpDelete(url), authHeader, null);
    }

    Result put(String url, String authHeader, String body) throws Exception {
        return send(new HttpPut(url), authHeader, body);
    }

    Result patch(String url, String authHeader, String operations) throws Exception {
        return send(new HttpPatch(url), authHeader,
                "{\"schemas\":[\"" + PATCH_SCHEMA + "\"],\"Operations\":[" + operations + "]}");
    }

    Result post(String url, String authHeader, String body) throws Exception {
        return send(new HttpPost(url), authHeader, body);
    }

    /** Creates a user as root and returns its URL; asserts 201. */
    String createUser(String userJsonBody) throws Exception {
        HttpPost post = new HttpPost(url("/Users"));
        post.addHeader(HttpHeaders.AUTHORIZATION, root());
        post.setEntity(new StringEntity("{\"schemas\":[\"" + USER_SCHEMA + "\"]," + userJsonBody + "}", SCIM_JSON));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            assertThat(resp.getCode()).as("create user").isEqualTo(HttpStatus.SC_CREATED);
            return baseUrl.toURI().resolve(resp.getHeader(HttpHeaders.LOCATION).getValue()).toString();
        }
    }

    /** Reads a resource as root; asserts 200. */
    JsonNode readAsRoot(String url) throws Exception {
        Result res = get(url, root());
        assertThat(res.status).as("root reads " + url).isEqualTo(HttpStatus.SC_OK);
        return res.body;
    }
}
