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

import com.independentid.scim.test.events.SignalsEventTestProfile;
import com.independentid.scim.test.misc.TestUtils;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

/**
 * The stream set-up of {@link SignalsEventTestProfile}, with the receive stream's issuer key fetched from an address
 * where nothing listens when the server starts. A test can start a key server there. The server log is also written to
 * a file.
 */
public class StreamKeyFetchProfile extends SignalsEventTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>(super.getConfigOverrides());
        map.put("scim.signals.rcv.iss.jwksUrl", "http://localhost:" + freePort() + "/jwks");
        map.put("scim.signals.jwks.refresh.interval", "1000");
        map.put("scim.signals.rcv.retry.max", "30");
        map.put("quarkus.log.file.enable", "true");
        map.put("quarkus.log.file.path", TestUtils.tempFile("StreamLog", ".log"));
        return map;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public String getConfigProfile() {
        return "StreamKeyFetchProfile";
    }
}
