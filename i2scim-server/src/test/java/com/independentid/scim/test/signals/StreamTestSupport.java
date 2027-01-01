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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.independentid.scim.serializer.JsonUtil;
import com.independentid.scim.test.events.MockSignalsServer;
import com.independentid.set.SecurityEventToken;
import com.independentid.set.SubjectIdentifier;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPatch;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.jose4j.jwt.NumericDate;

import java.util.List;
import java.util.UUID;

/**
 * Helpers for tests that work at the stream boundary: events are offered to the server through the mock stream
 * server's poll endpoint, published events are read from what the mock received, and the result is observed through
 * the server's HTTP interface.
 */
public final class StreamTestSupport {

    public static final String SERVER = "http://localhost:8081";
    public static final ContentType SCIM_JSON = ContentType.create("application/scim+json");
    public static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";
    public static final String PATCH_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:PatchOp";
    public static final String CREATE_FULL = "urn:ietf:params:scim:event:prov:create:full";

    private StreamTestSupport() {
    }

    /** An HTTP status with the parsed JSON body (null when the response had none). */
    public static class Result {
        public final int status;
        public final JsonNode body;
        public final String location;

        Result(int status, JsonNode body, String location) {
            this.status = status;
            this.body = body;
            this.location = location;
        }
    }

    private static Result send(HttpUriRequestBase req, String authHeader, String body) throws Exception {
        if (authHeader != null)
            req.addHeader("Authorization", authHeader);
        if (body != null)
            req.setEntity(new StringEntity(body, SCIM_JSON));
        try (CloseableHttpClient client = HttpClients.createDefault();
             CloseableHttpResponse resp = client.execute(req)) {
            String text = resp.getEntity() == null ? "" : EntityUtils.toString(resp.getEntity());
            JsonNode node = null;
            if (!text.isBlank()) {
                try {
                    node = JsonUtil.getJsonTree(text);
                } catch (Exception e) {
                    // Not a JSON body: leave it null.
                }
            }
            String location = resp.getFirstHeader("Location") == null ? null : resp.getFirstHeader("Location").getValue();
            return new Result(resp.getCode(), node, location);
        }
    }

    public static Result get(String path, String authHeader) throws Exception {
        return send(new HttpGet(SERVER + path), authHeader, null);
    }

    public static Result post(String path, String authHeader, String body) throws Exception {
        return send(new HttpPost(SERVER + path), authHeader, body);
    }

    public static Result patch(String path, String authHeader, String operations) throws Exception {
        return send(new HttpPatch(SERVER + path), authHeader,
                "{\"schemas\":[\"" + PATCH_SCHEMA + "\"],\"Operations\":[" + operations + "]}");
    }

    /**
     * Builds a create event for a new user as another node of the cluster would publish it.
     *
     * @return the event; the new user's id is the last path element of the subject's uri.
     */
    public static SecurityEventToken createUserEvent(String issuer, String audience, String id, String userName) {
        SecurityEventToken event = new SecurityEventToken();
        event.setJti(UUID.randomUUID().toString());
        event.setTxn(UUID.randomUUID().toString());
        event.setToe(NumericDate.now());
        if (issuer != null) event.setIssuer(issuer);
        if (audience != null) event.setAud(audience);

        SubjectIdentifier subject = SubjectIdentifier.NewSubjectIdentifier("scim").setId(id);
        subject.rtype = "User";
        subject.uri = "/Users/" + id;
        event.SetSubjectIdentifier(subject);

        ObjectNode data = JsonUtil.getMapper().createObjectNode();
        data.putArray("schemas").add(USER_SCHEMA);
        data.put("id", id);
        data.put("userName", userName);
        ObjectNode payload = JsonUtil.getMapper().createObjectNode();
        payload.set("data", data);
        event.AddEventPayload(CREATE_FULL, payload);
        return event;
    }

    /** Offers an event to the server on its next poll and waits until the server has taken it. */
    public static void offer(SecurityEventToken event) throws Exception {
        MockSignalsServer.addPollEvents(List.of(event));
        for (int i = 0; i < 20 && MockSignalsServer.getPendingPollCnt() > 0; i++)
            Thread.sleep(500);
        if (MockSignalsServer.getPendingPollCnt() > 0)
            throw new AssertionError("the server did not poll the offered event");
    }

    /** Waits up to the given number of seconds for the resource to exist; returns the last status seen. */
    public static int waitForStatus(String path, int wanted, int seconds) throws Exception {
        int status = -1;
        for (int i = 0; i < seconds * 2; i++) {
            status = get(path, null).status;
            if (status == wanted) return status;
            Thread.sleep(500);
        }
        return status;
    }
}
