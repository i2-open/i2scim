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
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bulk requests (RFC 7644 Section 3.7) under the access rules of {@code aciBulkAccessTest.json}. Subclasses bind a
 * backend through their {@code @TestProfile}.
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class AbstractBulkAccessTest extends AccessTestSupport {

    static final String BULK_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:BulkRequest";
    static final String EMMA_PWD = "SuperSecret-123";
    static final String EDGAR_PWD = "SuperSecret-456";

    /** A bulk create of a user; extra is further JSON members for the user, or an empty string. */
    static String createUserOp(String bulkId, String userName, String extra) {
        return "{\"method\":\"POST\",\"path\":\"/Users\",\"bulkId\":\"" + bulkId + "\",\"data\":{\"schemas\":[\""
                + USER_SCHEMA + "\"],\"userName\":\"" + userName + "\"" + (extra.isEmpty() ? "" : "," + extra) + "}}";
    }

    /** Sends a bulk request, asserts 200 for the request as a whole and returns the result entries. */
    JsonNode bulk(String authHeader, String... operations) throws Exception {
        return send(authHeader, "", operations);
    }

    /** As {@link #bulk}, with a failOnErrors limit. */
    JsonNode bulkWithLimit(String authHeader, int failOnErrors, String... operations) throws Exception {
        return send(authHeader, "\"failOnErrors\":" + failOnErrors + ",", operations);
    }

    private JsonNode send(String authHeader, String members, String... operations) throws Exception {
        Result res = post(url("/Bulk"), authHeader, "{\"schemas\":[\"" + BULK_SCHEMA + "\"]," + members
                + "\"Operations\":[" + String.join(",", operations) + "]}");
        assertThat(res.status).as("bulk request").isEqualTo(HttpStatus.SC_OK);
        return res.body.path("Operations");
    }

    /** The enroller of the access rules: may add users with userName, displayName, name and emails, and no more. */
    static String emma() {
        return basic("emma", EMMA_PWD);
    }

    /** The editor of the access rules: may add, change and remove users, with the same attributes as the enroller. */
    static String edgar() {
        return basic("edgar", EDGAR_PWD);
    }

    /** A bulk operation on the resource at a url; data is its JSON value, or null for none. */
    String changeOp(String method, String resourceUrl, String data) {
        int start = resourceUrl.contains("/Groups/") ? resourceUrl.indexOf("/Groups/") : resourceUrl.indexOf("/Users/");
        String path = resourceUrl.substring(start);
        return "{\"method\":\"" + method + "\",\"path\":\"" + path + "\"" + (data == null ? "" : ",\"data\":" + data) + "}";
    }

    /** Creates a group with no members as root and returns its URL. */
    String createGroup(String displayName) throws Exception {
        Result res = post(url("/Groups"), root(), "{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:Group\"],"
                + "\"displayName\":\"" + displayName + "\"}");
        assertThat(res.status).as("create group").isEqualTo(HttpStatus.SC_CREATED);
        return url("/Groups/" + res.body.path("id").asText());
    }

    /** A bulk PATCH adding one member to a group. */
    String addMemberOp(String groupUrl, String member) {
        return changeOp("PATCH", groupUrl, "{\"schemas\":[\"" + PATCH_SCHEMA + "\"],\"Operations\":[{\"op\":\"add\","
                + "\"path\":\"members\",\"value\":[{\"value\":\"" + member + "\"}]}]}");
    }

    /** The users stored under a user name, read as root. */
    JsonNode findUser(String userName) throws Exception {
        return readAsRoot(url("/Users?filter="
                + URLEncoder.encode("userName eq \"" + userName + "\"", StandardCharsets.UTF_8)));
    }

    @Test
    public void a_init() throws Exception {
        testUtils.resetProvider(true);

        createUser("\"userName\":\"emma\",\"password\":\"" + EMMA_PWD + "\",\"roles\":[{\"value\":\"enroller\"}]");
        createUser("\"userName\":\"edgar\",\"password\":\"" + EDGAR_PWD + "\",\"roles\":[{\"value\":\"editor\"}]");
    }

    @Test
    public void b_rootCreatesUser() throws Exception {
        JsonNode ops = bulk(root(), createUserOp("r1", "rootmade", "\"displayName\":\"Root Made\""));

        assertThat(ops.size()).as("one entry").isEqualTo(1);
        assertThat(ops.get(0).path("bulkId").asText()).isEqualTo("r1");
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        JsonNode found = findUser("rootmade");
        assertThat(found.path("totalResults").asInt()).as("user is stored").isEqualTo(1);
        assertThat(found.path("Resources").get(0).path("displayName").asText()).isEqualTo("Root Made");
    }

    @Test
    public void c_limitedActorCreatesUser() throws Exception {
        JsonNode ops = bulk(emma(), createUserOp("e1", "emmamade", "\"displayName\":\"Emma Made\""));

        assertThat(ops.size()).as("one entry").isEqualTo(1);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        JsonNode found = findUser("emmamade");
        assertThat(found.path("totalResults").asInt()).as("user is stored").isEqualTo(1);
        assertThat(found.path("Resources").get(0).path("displayName").asText()).isEqualTo("Emma Made");
    }

    @Test
    public void d_editorChangesAndDeletes() throws Exception {
        String putUrl = createUser("\"userName\":\"puttarget\",\"displayName\":\"Before Put\"");
        String patchUrl = createUser("\"userName\":\"patchtarget\",\"displayName\":\"Before Patch\"");
        String deleteUrl = createUser("\"userName\":\"deletetarget\"");

        JsonNode ops = bulk(edgar(),
                changeOp("PUT", putUrl, "{\"schemas\":[\"" + USER_SCHEMA
                        + "\"],\"userName\":\"puttarget\",\"displayName\":\"After Put\"}"),
                changeOp("PATCH", patchUrl, "{\"schemas\":[\"" + PATCH_SCHEMA + "\"],"
                        + "\"Operations\":[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"After Patch\"}]}"),
                changeOp("DELETE", deleteUrl, null));

        assertThat(ops.size()).as("three entries").isEqualTo(3);
        assertThat(ops.get(0).path("status").asText()).as("put status").isEqualTo("200");
        assertThat(ops.get(1).path("status").asText()).as("patch status").isEqualTo("200");
        assertThat(ops.get(2).path("status").asText()).as("delete status").isEqualTo("204");
        assertThat(readAsRoot(putUrl).path("displayName").asText()).isEqualTo("After Put");
        assertThat(readAsRoot(patchUrl).path("displayName").asText()).isEqualTo("After Patch");
        assertThat(get(deleteUrl, root()).status).as("deleted user").isEqualTo(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    public void e_malformedOperationKeepsItsOwnError() throws Exception {
        JsonNode ops = bulk(emma(),
                "{\"method\":\"POST\",\"path\":\"/Users\",\"bulkId\":\"nodata\"}",
                createUserOp("good", "besidebad", ""));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("bulkId").asText()).isEqualTo("nodata");
        assertThat(ops.get(0).path("status").asText()).as("malformed status").isEqualTo("400");
        assertThat(ops.get(1).path("bulkId").asText()).isEqualTo("good");
        assertThat(ops.get(1).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(findUser("besidebad").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
    }

    @Test
    public void f_deniedOperationBesideAllowedOne() throws Exception {
        String keptUrl = createUser("\"userName\":\"kept\"");

        JsonNode ops = bulk(emma(), createUserOp("allowed", "besidedenied", ""), changeOp("DELETE", keptUrl, null));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(ops.get(1).path("status").asText()).as("delete status").isEqualTo("403");
        assertThat(findUser("besidedenied").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
        assertThat(readAsRoot(keptUrl).path("userName").asText()).as("delete target").isEqualTo("kept");
    }

    @Test
    public void g_limitReachedBeforeAnythingRuns() throws Exception {
        String keptUrl = createUser("\"userName\":\"keptatone\"");

        JsonNode ops = bulkWithLimit(emma(), 1,
                createUserOp("ahead", "aheadofdenied", ""), changeOp("DELETE", keptUrl, null));

        assertThat(ops.size()).as("one entry").isEqualTo(1);
        assertThat(ops.get(0).path("method").asText()).isEqualTo("DELETE");
        assertThat(ops.get(0).path("status").asText()).as("delete status").isEqualTo("403");
        assertThat(findUser("aheadofdenied").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
        assertThat(readAsRoot(keptUrl).path("userName").asText()).as("delete target").isEqualTo("keptatone");
    }

    @Test
    public void h_twoDeniedReachTheLimit() throws Exception {
        String firstUrl = createUser("\"userName\":\"keptfirst\"");
        String secondUrl = createUser("\"userName\":\"keptsecond\"");

        JsonNode ops = bulkWithLimit(emma(), 2,
                createUserOp("one", "limittwoone", ""), changeOp("DELETE", firstUrl, null),
                createUserOp("two", "limittwotwo", ""),
                changeOp("PUT", secondUrl, "{\"schemas\":[\"" + USER_SCHEMA + "\"],\"userName\":\"keptsecond\"}"),
                createUserOp("three", "limittwothree", ""));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("method").asText()).isEqualTo("DELETE");
        assertThat(ops.get(0).path("status").asText()).as("delete status").isEqualTo("403");
        assertThat(ops.get(1).path("method").asText()).isEqualTo("PUT");
        assertThat(ops.get(1).path("status").asText()).as("put status").isEqualTo("403");
        for (String name : new String[]{"limittwoone", "limittwotwo", "limittwothree"})
            assertThat(findUser(name).path("totalResults").asInt()).as(name + " is not created").isEqualTo(0);
        assertThat(get(firstUrl, root()).status).as("delete target").isEqualTo(HttpStatus.SC_OK);
    }

    @Test
    public void i_oneDeniedBelowTheLimit() throws Exception {
        String keptUrl = createUser("\"userName\":\"keptbelow\"");

        JsonNode ops = bulkWithLimit(emma(), 2, createUserOp("before", "belowbefore", ""),
                changeOp("DELETE", keptUrl, null), createUserOp("after", "belowafter", ""));

        assertThat(ops.size()).as("three entries").isEqualTo(3);
        assertThat(ops.get(0).path("status").asText()).as("first create status").isEqualTo("201");
        assertThat(ops.get(1).path("status").asText()).as("delete status").isEqualTo("403");
        assertThat(ops.get(2).path("status").asText()).as("second create status").isEqualTo("201");
        assertThat(findUser("belowbefore").path("totalResults").asInt()).isEqualTo(1);
        assertThat(findUser("belowafter").path("totalResults").asInt()).isEqualTo(1);
        assertThat(get(keptUrl, root()).status).as("delete target").isEqualTo(HttpStatus.SC_OK);
    }

    @Test
    public void j_runtimeFailureCountsTowardTheLimit() throws Exception {
        createUser("\"userName\":\"taken\"");

        JsonNode ops = bulkWithLimit(emma(), 1, createUserOp("first", "beforeconflict", ""),
                createUserOp("dup", "taken", ""), createUserOp("last", "afterconflict", ""));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("first create status").isEqualTo("201");
        assertThat(ops.get(1).path("bulkId").asText()).isEqualTo("dup");
        assertThat(ops.get(1).path("status").asText()).as("conflict status").isEqualTo("409");
        assertThat(findUser("beforeconflict").path("totalResults").asInt()).isEqualTo(1);
        assertThat(findUser("afterconflict").path("totalResults").asInt()).as("not reached").isEqualTo(0);
    }

    @Test
    public void k_deniedOperationWithReference() throws Exception {
        String groupUrl = createGroup("Closed Group");

        JsonNode ops = bulk(emma(), createUserOp("u1", "referred", ""), addMemberOp(groupUrl, "bulkId:u1"));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(ops.get(1).path("status").asText()).as("patch status").isEqualTo("403");
        assertThat(findUser("referred").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
        assertThat(readAsRoot(groupUrl).path("members").size()).as("group members").isEqualTo(0);
    }

    @Test
    public void l_allowedOperationWithReference() throws Exception {
        String groupUrl = createGroup("Open Group");

        JsonNode ops = bulk(edgar(), createUserOp("u1", "joined", ""), addMemberOp(groupUrl, "bulkId:u1"));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(ops.get(1).path("status").asText()).as("patch status").isEqualTo("200");
        String userId = findUser("joined").path("Resources").get(0).path("id").asText();
        assertThat(userId).as("user id").isNotEmpty();
        JsonNode members = readAsRoot(groupUrl).path("members");
        assertThat(members.size()).as("group members").isEqualTo(1);
        assertThat(members.get(0).path("value").asText()).as("member value").isEqualTo(userId);
    }

    @Test
    public void m_undefinedReference() throws Exception {
        String groupUrl = createGroup("Untouched Group");

        JsonNode ops = bulk(edgar(), createUserOp("u1", "unrelated", ""), addMemberOp(groupUrl, "bulkId:nosuch"));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(ops.get(1).path("status").asText()).as("patch status").isEqualTo("400");
        assertThat(readAsRoot(groupUrl).path("members").size()).as("group members").isEqualTo(0);
    }

    @Test
    public void n_pathWithNoRuleForTheActor() throws Exception {
        JsonNode ops = bulk(emma(), "{\"method\":\"POST\",\"path\":\"/Groups\",\"bulkId\":\"g1\",\"data\":{"
                + "\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:Group\"],\"displayName\":\"Emma Group\"}}");

        assertThat(ops.size()).as("one entry").isEqualTo(1);
        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("403");
        JsonNode found = readAsRoot(url("/Groups?filter="
                + URLEncoder.encode("displayName eq \"Emma Group\"", StandardCharsets.UTF_8)));
        assertThat(found.path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void o_createStoresOnlyAllowedAttributes() throws Exception {
        JsonNode ops = bulk(emma(), createUserOp("o1", "narrowed",
                "\"displayName\":\"Narrowed\",\"title\":\"Chief\",\"roles\":[{\"value\":\"admin\"}]"));

        assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
        JsonNode stored = findUser("narrowed").path("Resources").path(0);
        assertThat(stored.path("displayName").asText()).isEqualTo("Narrowed");
        assertThat(stored.has("title")).as("title is stored").isFalse();
        assertThat(stored.has("roles")).as("roles are stored").isFalse();
    }

    @Test
    public void p_putChangesOnlyAllowedAttributes() throws Exception {
        String putUrl = createUser("\"userName\":\"putlimited\",\"displayName\":\"Before\",\"title\":\"Engineer\"");

        JsonNode ops = bulk(edgar(), changeOp("PUT", putUrl, "{\"schemas\":[\"" + USER_SCHEMA
                + "\"],\"userName\":\"putlimited\",\"displayName\":\"After\",\"title\":\"Chief\"}"));

        assertThat(ops.get(0).path("status").asText()).as("put status").isEqualTo("200");
        JsonNode stored = readAsRoot(putUrl);
        assertThat(stored.path("displayName").asText()).isEqualTo("After");
        assertThat(stored.path("title").asText()).as("title after PUT").isEqualTo("Engineer");
    }

    @Test
    public void q_patchByPathToAttributeNotAllowed() throws Exception {
        String patchUrl = createUser("\"userName\":\"patchlimited\",\"displayName\":\"Before\",\"title\":\"Engineer\"");
        JsonNode before = readAsRoot(patchUrl);

        JsonNode ops = bulk(edgar(), changeOp("PATCH", patchUrl, "{\"schemas\":[\"" + PATCH_SCHEMA + "\"],"
                + "\"Operations\":[{\"op\":\"replace\",\"path\":\"displayName\",\"value\":\"After\"},"
                + "{\"op\":\"replace\",\"path\":\"title\",\"value\":\"Chief\"}]}"));

        assertThat(ops.get(0).path("status").asText()).as("patch status").isEqualTo("403");
        assertThat(readAsRoot(patchUrl)).as("record after the refused PATCH").isEqualTo(before);
    }

    @Test
    public void r_anonymousRequestWithNothingAllowed() throws Exception {
        String keptUrl = createUser("\"userName\":\"keptfromanonymous\"");

        Result res = post(url("/Bulk"), null, "{\"schemas\":[\"" + BULK_SCHEMA + "\"],\"Operations\":["
                + createUserOp("r1", "anonmade", "") + "," + changeOp("DELETE", keptUrl, null) + "]}");

        assertThat(res.status).as("anonymous bulk request").isEqualTo(HttpStatus.SC_UNAUTHORIZED);
        assertThat(findUser("anonmade").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
        assertThat(get(keptUrl, root()).status).as("delete target").isEqualTo(HttpStatus.SC_OK);
    }
}
