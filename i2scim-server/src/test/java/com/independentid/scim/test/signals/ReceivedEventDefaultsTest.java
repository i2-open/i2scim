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
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Received events when the receive stream has no issuer, audience or key configured.
 */
@QuarkusTest
@TestProfile(StreamNoKeyLogProfile.class)
public class ReceivedEventDefaultsTest {

    @Test
    public void eventFromAnyIssuerForAnyAudienceIsApplied() throws Exception {
        MockSignalsServer.reset();
        String id = UUID.randomUUID().toString();

        StreamTestSupport.offer(StreamTestSupport.createUserEvent("another-issuer.io", "another-audience.com", id, "rcv-def-" + id));

        assertThat(StreamTestSupport.waitForStatus("/Users/" + id, 200, 10))
                .as("user named by the event").isEqualTo(200);
    }
}
