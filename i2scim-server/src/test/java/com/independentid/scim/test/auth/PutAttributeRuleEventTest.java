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
 * Events published for a PUT made under an access rule that names the attributes an actor may modify.
 */
@QuarkusTest
@TestProfile(ScimBasicAuthSignalsTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class PutAttributeRuleEventTest extends AccessTestSupport {

    static final String ALICE_PWD = "SuperSecret-123";
    static final String PUT_FULL = "urn:ietf:params:scim:event:prov:put:full";
    static final String ACCOUNT_DISABLED = "https://schemas.openid.net/secevent/risc/event-type/account-disabled";
    static final String ACCOUNT_ENABLED = "https://schemas.openid.net/secevent/risc/event-type/account-enabled";

    static String aliceUrl = null;

    private static SecurityEventToken find(List<SecurityEventToken> tokens, String eventUri) {
        for (SecurityEventToken token : tokens) {
            JsonNode events = token.GetEvents();
            if (events != null && events.has(eventUri))
                return token;
        }
        return null;
    }

    @Test
    public void a_createUser() throws Exception {
        testUtils.resetProvider(true);

        aliceUrl = createUser("\"userName\":\"alice\",\"password\":\"" + ALICE_PWD + "\","
                + "\"displayName\":\"Alice A\",\"title\":\"Engineer\",\"active\":true");
    }

    @Test
    public void b_putByLimitedUserPublishesOnlyAllowedChanges() throws Exception {
        MockSignalsServer.reset();

        // aciSecurityTest.json: a user may modify displayName, emails, nickName, addresses and phoneNumbers of self.
        Result res = put(aliceUrl, basic("alice", ALICE_PWD),
                "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"alice\","
                        + "\"displayName\":\"Alice B\",\"title\":\"Engineer\",\"active\":false}");
        assertThat(res.status).as("alice replaces her own record").isEqualTo(HttpStatus.SC_OK);

        // Event publication is asynchronous.
        SecurityEventToken putEvent = null;
        for (int i = 0; i < 15 && putEvent == null; i++) {
            putEvent = find(MockSignalsServer.getAllReceived(), PUT_FULL);
            if (putEvent == null) Thread.sleep(1000);
        }
        assertThat(putEvent).as("PUT event received by the stream server").isNotNull();
        // Let any further events of the same request arrive.
        Thread.sleep(2000);

        JsonNode data = putEvent.GetEvent(PUT_FULL).path("data");
        assertThat(data.path("displayName").asText()).as("displayName in the PUT event").isEqualTo("Alice B");
        assertThat(data.has("active")).as("active in the PUT event").isFalse();

        // Only the events of the PUT request: the create's events may still be arriving.
        List<SecurityEventToken> received = new ArrayList<>();
        for (SecurityEventToken token : MockSignalsServer.getAllReceived())
            if (putEvent.getTxn().equals(token.getTxn()))
                received.add(token);
        assertThat(find(received, PUT_FULL)).as("PUT event found by its transaction").isNotNull();
        assertThat(find(received, ACCOUNT_DISABLED)).as("account disabled event").isNull();
        assertThat(find(received, ACCOUNT_ENABLED)).as("account enabled event").isNull();
    }
}
