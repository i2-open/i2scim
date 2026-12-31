/*
 * Copyright 2021.  Independent Identity Incorporated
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

import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPatch;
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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP Basic authentication of internal (SCIM-stored) users: only the user's actual password authenticates.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthMemoryTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class BasicAuthPasswordTest {

    static final String USER = "alice";
    static final String PASSWORD = "SuperSecret-123";

    static String aliceUrl = null;

    @Inject
    ConfigMgr cmgr;

    @Inject
    TestUtils testUtils;

    @TestHTTPResource("/")
    URL baseUrl;

    private static String basic(String user, String pwd) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + pwd).getBytes(StandardCharsets.UTF_8));
    }

    private int getAliceAs(String user, String pwd) throws Exception {
        HttpGet get = new HttpGet(aliceUrl);
        get.addHeader(HttpHeaders.AUTHORIZATION, basic(user, pwd));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            return resp.getCode();
        }
    }

    @Test
    public void a_createInternalUser() throws Exception {
        testUtils.resetProvider(true);

        HttpPost post = new HttpPost(TestUtils.mapPathToReqUrl(baseUrl, "/Users"));
        post.addHeader(HttpHeaders.AUTHORIZATION, basic(cmgr.getRootUser(), cmgr.getRootPassword()));
        post.setEntity(new StringEntity(
                "{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:User\"],"
                        + "\"userName\":\"" + USER + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"Alice A\"}",
                ContentType.create("application/scim+json")));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            assertThat(resp.getCode()).as("root creates alice").isEqualTo(HttpStatus.SC_CREATED);
            aliceUrl = baseUrl.toURI().resolve(resp.getHeader(HttpHeaders.LOCATION).getValue()).toString();
        }
    }

    @Test
    public void b_correctPasswordAuthenticates() throws Exception {
        assertThat(getAliceAs(USER, PASSWORD))
                .as("alice reads her own record with her password")
                .isEqualTo(HttpStatus.SC_OK);
    }

    @Test
    public void c_wrongPasswordIsRejected() throws Exception {
        assertThat(getAliceAs(USER, "x"))
                .as("wrong password")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    public void d_multiWordPasswordIsRejected() throws Exception {
        assertThat(getAliceAs(USER, "x or id pr"))
                .as("wrong multi-word password")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    public void e_credentialsAreNotWrittenToStdout() throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            getAliceAs(USER, PASSWORD);
        } finally {
            System.setOut(original);
        }
        assertThat(captured.toString(StandardCharsets.UTF_8))
                .as("server stdout while handling a Basic-authenticated request")
                .doesNotContain(basic(USER, PASSWORD).substring("Basic ".length()));
    }

    private int patchAliceDisplayNameAs(String user, String pwd, String displayName) throws Exception {
        HttpPatch patch = new HttpPatch(aliceUrl);
        patch.addHeader(HttpHeaders.AUTHORIZATION, basic(user, pwd));
        patch.setEntity(new StringEntity(
                "{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:PatchOp\"],"
                        + "\"Operations\":[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"" + displayName + "\"}]}",
                ContentType.create("application/scim+json")));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(patch)) {
            return resp.getCode();
        }
    }

    private String readAliceAsRoot() throws Exception {
        HttpGet get = new HttpGet(aliceUrl);
        get.addHeader(HttpHeaders.AUTHORIZATION, basic(cmgr.getRootUser(), cmgr.getRootPassword()));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            return EntityUtils.toString(resp.getEntity());
        }
    }

    @Test
    public void f_modifyRequiresCorrectPassword() throws Exception {
        assertThat(patchAliceDisplayNameAs(USER, "x or id pr", "Changed A"))
                .as("modify with wrong multi-word password")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        assertThat(readAliceAsRoot())
                .as("record is unchanged after the rejected modify")
                .contains("Alice A")
                .doesNotContain("Changed A");

        assertThat(patchAliceDisplayNameAs(USER, PASSWORD, "Alice B"))
                .as("alice modifies her own displayName with her password")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(readAliceAsRoot())
                .as("record after the accepted modify")
                .contains("Alice B");
    }

    @Test
    public void g_emptyPasswordIsRejected() throws Exception {
        HttpPost post = new HttpPost(TestUtils.mapPathToReqUrl(baseUrl, "/Users"));
        post.addHeader(HttpHeaders.AUTHORIZATION, basic(cmgr.getRootUser(), cmgr.getRootPassword()));
        post.setEntity(new StringEntity(
                "{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:User\"],"
                        + "\"userName\":\"bob\",\"displayName\":\"Bob B\"}",
                ContentType.create("application/scim+json")));
        String bobUrl;
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            assertThat(resp.getCode()).as("root creates bob").isEqualTo(HttpStatus.SC_CREATED);
            bobUrl = baseUrl.toURI().resolve(resp.getHeader(HttpHeaders.LOCATION).getValue()).toString();
        }

        HttpGet get = new HttpGet(bobUrl);
        get.addHeader(HttpHeaders.AUTHORIZATION, basic("bob", ""));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            assertThat(resp.getCode())
                    .as("empty password for a user with no password set")
                    .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        }
        assertThat(getAliceAs(USER, ""))
                .as("empty password for a user with a password set")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }
}
