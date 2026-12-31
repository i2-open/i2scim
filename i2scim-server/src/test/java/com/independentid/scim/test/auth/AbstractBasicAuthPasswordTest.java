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

import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.http.TestHTTPResource;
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
 * Subclasses bind a backend through their {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractBasicAuthPasswordTest {

    static final String USER = "alice";
    static final String PASSWORD = "SuperSecret-123";

    static String aliceUrl = null;

    @Inject
    ConfigMgr cmgr;

    @Inject
    TestUtils testUtils;

    @TestHTTPResource("/")
    URL baseUrl;

    private static String basicAuthHeader(String user, String pwd) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + pwd).getBytes(StandardCharsets.UTF_8));
    }

    private static final ContentType SCIM_JSON = ContentType.create("application/scim+json");

    private String rootAuthHeader() {
        return basicAuthHeader(cmgr.getRootUser(), cmgr.getRootPassword());
    }

    private int getStatus(String url, String authHeader) throws Exception {
        HttpGet get = new HttpGet(url);
        get.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
        try (CloseableHttpResponse resp = TestUtils.executeRequest(get)) {
            return resp.getCode();
        }
    }

    private int getAliceAs(String user, String pwd) throws Exception {
        return getStatus(aliceUrl, basicAuthHeader(user, pwd));
    }

    /** Creates a user and returns its URL; asserts 201. */
    private String createUser(String authHeader, String userJsonBody) throws Exception {
        HttpPost post = new HttpPost(TestUtils.mapPathToReqUrl(baseUrl, "/Users"));
        post.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
        post.setEntity(new StringEntity(
                "{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:User\"]," + userJsonBody + "}", SCIM_JSON));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(post)) {
            assertThat(resp.getCode()).as("create user").isEqualTo(HttpStatus.SC_CREATED);
            return baseUrl.toURI().resolve(resp.getHeader(HttpHeaders.LOCATION).getValue()).toString();
        }
    }

    @Test
    public void a_createInternalUser() throws Exception {
        testUtils.resetProvider(true);

        aliceUrl = createUser(rootAuthHeader(),
                "\"userName\":\"" + USER + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"Alice A\"");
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
                .doesNotContain(basicAuthHeader(USER, PASSWORD).substring("Basic ".length()));
    }

    private int patchAliceDisplayNameAs(String user, String pwd, String displayName) throws Exception {
        HttpPatch patch = new HttpPatch(aliceUrl);
        patch.addHeader(HttpHeaders.AUTHORIZATION, basicAuthHeader(user, pwd));
        patch.setEntity(new StringEntity(
                "{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:PatchOp\"],"
                        + "\"Operations\":[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"" + displayName + "\"}]}",
                SCIM_JSON));
        try (CloseableHttpResponse resp = TestUtils.executeRequest(patch)) {
            return resp.getCode();
        }
    }

    private String readAliceAsRoot() throws Exception {
        HttpGet get = new HttpGet(aliceUrl);
        get.addHeader(HttpHeaders.AUTHORIZATION, rootAuthHeader());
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
        String bobUrl = createUser(rootAuthHeader(), "\"userName\":\"bob\",\"displayName\":\"Bob B\"");

        assertThat(getStatus(bobUrl, basicAuthHeader("bob", "")))
                .as("empty password for a user with no password set")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        assertThat(getAliceAs(USER, ""))
                .as("empty password for a user with a password set")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    public void h_userWithRolesAuthenticates() throws Exception {
        String carolUrl = createUser(rootAuthHeader(),
                "\"userName\":\"carol\",\"password\":\"Other-Secret-456\",\"roles\":[{\"value\":\"admin\"}]");

        assertThat(getStatus(carolUrl, basicAuthHeader("carol", "Other-Secret-456")))
                .as("user with a roles value reads her own record with her password")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(getStatus(carolUrl, basicAuthHeader("carol", "x")))
                .as("user with a roles value, wrong password")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);

        // aciSecurityTest.json grants the admin role full rights, including add.
        createUser(basicAuthHeader("carol", "Other-Secret-456"), "\"userName\":\"dave\"");
    }
}
