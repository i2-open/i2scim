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
package com.independentid.scim.test.signals;

import com.independentid.scim.test.events.MockSignalsServer;
import com.independentid.scim.test.events.SignalsEventTestProfile;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Received events and the issuer and audience configured for the receive stream. The profile sets
 * {@code scim.signals.rcv.iss} to {@code myissuer.io} and {@code scim.signals.rcv.aud} to {@code example.com}.
 */
@QuarkusTest
@TestProfile(SignalsEventTestProfile.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
public class ReceivedEventCheckTest {

    @Test
    public void a_eventFromAnotherIssuerIsNotApplied() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();

        StreamTestSupport.offer(StreamTestSupport.createUserEvent("another-issuer.io", "example.com", id, "rcv-iss-" + id));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 5))
                .as("user named by the event").isEqualTo(404);
    }

    @Test
    public void b_eventForAnotherAudienceIsNotApplied() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();

        StreamTestSupport.offer(StreamTestSupport.createUserEvent("myissuer.io", "another-audience.com", id, "rcv-aud-" + id));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 5))
                .as("user named by the event").isEqualTo(404);
    }

    @Test
    public void c_eventWithConfiguredIssuerAndAudienceIsApplied() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();

        StreamTestSupport.offer(StreamTestSupport.createUserEvent("myissuer.io", "monitor.example.com,example.com", id, "rcv-ok-" + id));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 10))
                .as("user named by the event").isEqualTo(200);
    }
}
