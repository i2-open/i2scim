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
import com.independentid.scim.test.events.MockSignalsServer;
import com.independentid.set.SecurityEventToken;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Content of the events published for a PATCH.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthSignalsTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class PatchEventContentTest extends AccessTestSupport {

    static final String PATCH_FULL = "urn:ietf:params:scim:event:prov:patch:full";
    static final String PATCH_NOTICE = "urn:ietf:params:scim:event:prov:patch:notice";

    static String aliceUrl = null;

    /** The payloads of the given type received so far. */
    private static List<JsonNode> received(String eventUri) {
        List<JsonNode> payloads = new ArrayList<>();
        for (SecurityEventToken token : MockSignalsServer.getAllReceived()) {
            JsonNode events = token.GetEvents();
            if (events != null && events.has(eventUri))
                payloads.add(events.get(eventUri));
        }
        return payloads;
    }

    /** Waits for the full event of a PATCH, then lets any further events of the same request arrive. */
    private static void awaitPatchEvents() throws Exception {
        for (int i = 0; i < 20 && received(PATCH_FULL).isEmpty(); i++)
            Thread.sleep(500);
        Thread.sleep(2000);
    }

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);
        aliceUrl = createUser("\"userName\":\"alice\",\"password\":\"First-Secret-1\",\"displayName\":\"Alice A\"");
    }

    @Test
    public void b_patchByPath() throws Exception {
        MockSignalsServer.reset();

        Result res = patch(aliceUrl, root(),
                "{\"op\":\"replace\",\"path\":\"password\",\"value\":\"Second-Secret-2\"},"
                        + "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice B\"}");
        assertThat(res.status).as("patch by path").isEqualTo(HttpStatus.SC_OK);
        awaitPatchEvents();

        List<JsonNode> full = received(PATCH_FULL);
        assertThat(full).as("full events").hasSize(1);
        assertThat(full.get(0).path("data").path("Operations").toString()).as("operations in the full event")
                .isEqualTo("[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice B\"}]");
        List<JsonNode> notice = received(PATCH_NOTICE);
        assertThat(notice).as("notice events").hasSize(1);
        assertThat(notice.get(0).path("attributes").toString()).as("attributes in the notice event")
                .isEqualTo("[\"displayName\"]");
    }

    @Test
    public void c_patchWithoutPath() throws Exception {
        MockSignalsServer.reset();

        Result res = patch(aliceUrl, root(),
                "{\"op\":\"replace\",\"value\":{\"password\":\"Third-Secret-3\",\"displayName\":\"Alice C\"}}");
        assertThat(res.status).as("patch without a path").isEqualTo(HttpStatus.SC_OK);
        awaitPatchEvents();

        List<JsonNode> full = received(PATCH_FULL);
        assertThat(full).as("full events").hasSize(1);
        assertThat(full.get(0).path("data").path("Operations").toString()).as("operations in the full event")
                .isEqualTo("[{\"op\":\"replace\",\"value\":{\"displayName\":\"Alice C\"}}]");
        List<JsonNode> notice = received(PATCH_NOTICE);
        assertThat(notice).as("notice events").hasSize(1);
        assertThat(notice.get(0).path("attributes").toString()).as("attributes in the notice event")
                .isEqualTo("[\"displayName\"]");
    }

    @Test
    public void d_patchOfPasswordOnly() throws Exception {
        MockSignalsServer.reset();

        Result res = patch(aliceUrl, root(),
                "{\"op\":\"replace\",\"path\":\"password\",\"value\":\"Fourth-Secret-4\"}");
        assertThat(res.status).as("patch by path").isEqualTo(HttpStatus.SC_OK);
        res = patch(aliceUrl, root(),
                "{\"op\":\"replace\",\"value\":{\"password\":\"Fifth-Secret-5\"}}");
        assertThat(res.status).as("patch without a path").isEqualTo(HttpStatus.SC_OK);

        // A later change that is published: by the time its events arrive, those of the first two would have as well.
        res = patch(aliceUrl, root(),
                "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice D\"}");
        assertThat(res.status).as("patch of displayName").isEqualTo(HttpStatus.SC_OK);
        awaitPatchEvents();

        assertThat(received(PATCH_FULL)).as("full events").hasSize(1);
        assertThat(received(PATCH_FULL).get(0).path("data").path("Operations").toString())
                .isEqualTo("[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice D\"}]");
        assertThat(received(PATCH_NOTICE)).as("notice events").hasSize(1);
    }

    @Test
    public void e_passwordIsChangedOnTheServer() throws Exception {
        assertPasswordChange("{\"op\":\"replace\",\"path\":\"password\",\"value\":\"Sixth-Secret-6\"},"
                + "{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"Alice E\"}", "Fifth-Secret-5", "Sixth-Secret-6");
        assertPasswordChange("{\"op\":\"replace\",\"value\":{\"password\":\"Seventh-Secret-7\",\"displayName\":\"Alice F\"}}",
                "Sixth-Secret-6", "Seventh-Secret-7");
        assertPasswordChange("{\"op\":\"replace\",\"path\":\"password\",\"value\":\"Eighth-Secret-8\"}",
                "Seventh-Secret-7", "Eighth-Secret-8");
    }

    private void assertPasswordChange(String operations, String oldPassword, String newPassword) throws Exception {
        assertThat(get(aliceUrl, basic("alice", oldPassword)).status).as("current password before the patch")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(patch(aliceUrl, root(), operations).status).as("patch").isEqualTo(HttpStatus.SC_OK);
        assertThat(get(aliceUrl, basic("alice", newPassword)).status).as("new password after the patch")
                .isEqualTo(HttpStatus.SC_OK);
        assertThat(get(aliceUrl, basic("alice", oldPassword)).status).as("old password after the patch")
                .isEqualTo(HttpStatus.SC_UNAUTHORIZED);
    }
}
