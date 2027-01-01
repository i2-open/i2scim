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
import java.util.ArrayList;
import java.util.List;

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
    static final String GINA_PWD = "SuperSecret-789";
    static final String MAX_PWD = "SuperSecret-321";
    static final String NORA_PWD = "SuperSecret-654";
    static final String GROUP_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:Group";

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

    /**
     * The grouper of the access rules: may add users as the enroller does, add groups with displayName and members, and
     * change or remove the groups whose displayName starts with Open.
     */
    static String gina() {
        return basic("gina", GINA_PWD);
    }

    /** The matcher of the access rules: may add users as the enroller does, and groups whose member is not bulkId:mu. */
    static String max() {
        return basic("max", MAX_PWD);
    }

    /** The narrow actor of the access rules: may add users as the enroller does, and groups with the member fixed-member. */
    static String nora() {
        return basic("nora", NORA_PWD);
    }

    /** A bulk create of a group; members are member values, each a real id or a Bulk reference. */
    static String createGroupOp(String bulkId, String displayName, String... members) {
        StringBuilder values = new StringBuilder();
        for (String member : members)
            values.append(values.length() == 0 ? "" : ",").append("{\"value\":\"").append(member).append("\"}");
        return "{\"method\":\"POST\",\"path\":\"/Groups\",\"bulkId\":\"" + bulkId + "\",\"data\":{\"schemas\":[\""
                + GROUP_SCHEMA + "\"],\"displayName\":\"" + displayName + "\""
                + (members.length == 0 ? "" : ",\"members\":[" + values + "]") + "}}";
    }

    /** A bulk PATCH, addressed by a path, adding one member to a group. */
    static String addMemberByPathOp(String path, String member) {
        return "{\"method\":\"PATCH\",\"path\":\"" + path + "\",\"data\":{\"schemas\":[\"" + PATCH_SCHEMA
                + "\"],\"Operations\":[{\"op\":\"add\",\"path\":\"members\",\"value\":[{\"value\":\"" + member + "\"}]}]}}";
    }

    /** The groups stored under a display name, read as root. */
    JsonNode findGroup(String displayName) throws Exception {
        return readAsRoot(url("/Groups?filter="
                + URLEncoder.encode("displayName eq \"" + displayName + "\"", StandardCharsets.UTF_8)));
    }

    /** Asserts the bulkId and status of each entry, in order. Each expectation is "bulkId status". */
    static void assertEntries(JsonNode ops, String... expected) {
        List<String> actual = new ArrayList<>();
        for (JsonNode op : ops)
            actual.add(op.path("bulkId").asText() + " " + op.path("status").asText());
        assertThat(actual).as("entries, as bulkId and status, in the order sent").containsExactly(expected);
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
        createUser("\"userName\":\"gina\",\"password\":\"" + GINA_PWD
                + "\",\"roles\":[{\"value\":\"enroller\"},{\"value\":\"grouper\"}]");
        createUser("\"userName\":\"max\",\"password\":\"" + MAX_PWD
                + "\",\"roles\":[{\"value\":\"enroller\"},{\"value\":\"matcher\"}]");
        createUser("\"userName\":\"nora\",\"password\":\"" + NORA_PWD
                + "\",\"roles\":[{\"value\":\"enroller\"},{\"value\":\"narrow\"}]");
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
    public void ja_knownFailureLaterInTheRequestCountsFromTheStart() throws Exception {
        String keptUrl = createUser("\"userName\":\"keptbylimit\"");
        createUser("\"userName\":\"takenbylimit\"");

        // The refused delete is known before anything runs, so the conflict is the second error and stops the request.
        JsonNode ops = bulkWithLimit(emma(), 2, createUserOp("ka", "knownfirst", ""),
                createUserOp("kb", "takenbylimit", ""), createUserOp("kc", "knownlast", ""),
                changeOp("DELETE", keptUrl, null));

        assertThat(ops.size()).as("the create, the conflict and the refused delete").isEqualTo(3);
        assertThat(ops.get(0).path("status").asText()).as("first create status").isEqualTo("201");
        assertThat(ops.get(1).path("bulkId").asText()).isEqualTo("kb");
        assertThat(ops.get(1).path("status").asText()).as("conflict status").isEqualTo("409");
        assertThat(ops.get(2).path("method").asText()).isEqualTo("DELETE");
        assertThat(ops.get(2).path("status").asText()).as("delete status").isEqualTo("403");
        assertThat(findUser("knownfirst").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
        assertThat(findUser("knownlast").path("totalResults").asInt()).as("not reached").isEqualTo(0);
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
    public void ma_referenceToOperationThatCreatesNothing() throws Exception {
        String deleteUrl = createUser("\"userName\":\"deletedbyreference\"");
        String putUrl = createUser("\"userName\":\"putbyreference\",\"displayName\":\"Before Reference\"");
        String delete = changeOp("DELETE", deleteUrl, null).replaceFirst("\\{", "{\"bulkId\":\"gone\",");

        // A Bulk reference stands for a resource the request creates; a delete creates none.
        JsonNode ops = bulk(edgar(), delete, changeOp("PUT", putUrl, "{\"schemas\":[\"" + USER_SCHEMA
                + "\"],\"userName\":\"putbyreference\",\"displayName\":\"bulkId:gone\"}"));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("status").asText()).as("delete status").isEqualTo("204");
        assertThat(ops.get(1).path("status").asText()).as("put status").isEqualTo("400");
        assertThat(ops.get(1).path("response").path("scimType").asText()).as("error type").isEqualTo("invalidValue");
        assertThat(ops.get(1).path("response").path("detail").asText()).as("error detail").contains("creates no resource");
        assertThat(readAsRoot(putUrl).path("displayName").asText()).as("not changed").isEqualTo("Before Reference");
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

    @Test
    public void s_referenceToLaterOperation() throws Exception {
        String groupUrl = createGroup("Forward Group");

        JsonNode ops = bulk(edgar(), addMemberOp(groupUrl, "bulkId:later"), createUserOp("later", "definedlater", ""));

        assertThat(ops.size()).as("two entries").isEqualTo(2);
        assertThat(ops.get(0).path("method").asText()).as("first entry, in the order sent").isEqualTo("PATCH");
        assertThat(ops.get(0).path("status").asText()).as("patch status").isEqualTo("200");
        assertThat(ops.get(1).path("bulkId").asText()).as("second entry, in the order sent").isEqualTo("later");
        assertThat(ops.get(1).path("status").asText()).as("create status").isEqualTo("201");
        String userId = findUser("definedlater").path("Resources").get(0).path("id").asText();
        assertThat(userId).as("user id").isNotEmpty();
        JsonNode members = readAsRoot(groupUrl).path("members");
        assertThat(members.size()).as("group members").isEqualTo(1);
        assertThat(members.get(0).path("value").asText()).as("member value").isEqualTo(userId);
    }

    @Test
    public void t_noForwardReferenceRunsInTheOrderSent() throws Exception {
        String oldUrl = createUser("\"userName\":\"reused\",\"displayName\":\"Old\"");
        String groupUrl = createGroup("Order Group");

        // Run in any other order, the create would meet the user name still in use.
        JsonNode ops = bulk(edgar(), changeOp("DELETE", oldUrl, null),
                createUserOp("again", "reused", "\"displayName\":\"New\""), addMemberOp(groupUrl, "bulkId:again"));

        assertThat(ops.size()).as("three entries").isEqualTo(3);
        assertThat(ops.get(0).path("status").asText()).as("delete status").isEqualTo("204");
        assertThat(ops.get(1).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(ops.get(2).path("status").asText()).as("patch status").isEqualTo("200");
        JsonNode found = findUser("reused");
        assertThat(found.path("totalResults").asInt()).as("users named reused").isEqualTo(1);
        assertThat(found.path("Resources").get(0).path("displayName").asText()).isEqualTo("New");
    }

    @Test
    public void u_malformedOperationReachesTheLimitBeforeAnythingRuns() throws Exception {
        JsonNode ops = bulkWithLimit(emma(), 1, createUserOp("ahead", "aheadofmalformed", ""),
                "{\"method\":\"POST\",\"path\":\"/Users\",\"bulkId\":\"nodata\"}");

        assertEntries(ops, "nodata 400");
        assertThat(findUser("aheadofmalformed").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void v_undefinedReferenceReachesTheLimitBeforeAnythingRuns() throws Exception {
        JsonNode ops = bulkWithLimit(gina(), 1, createUserOp("ahead", "aheadofundefined", ""),
                createGroupOp("orphan", "Orphan Group", "bulkId:nosuch"));

        assertEntries(ops, "orphan 400");
        assertThat(ops.get(0).path("response").path("scimType").asText()).isEqualTo("invalidValue");
        assertThat(findUser("aheadofundefined").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
        assertThat(findGroup("Orphan Group").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void w_referenceLoop() throws Exception {
        JsonNode ops = bulk(gina(), createGroupOp("ga", "Loop A", "bulkId:gb"), createGroupOp("gb", "Loop B", "bulkId:ga"),
                createGroupOp("gc", "Loop Dependent", "bulkId:ga"), createUserOp("beside", "besideloop", ""));

        assertEntries(ops, "ga 409", "gb 409", "gc 409", "beside 201");
        assertThat(ops.get(0).path("response").path("status").asText()).as("error body status").isEqualTo("409");
        for (String name : new String[]{"Loop A", "Loop B", "Loop Dependent"})
            assertThat(findGroup(name).path("totalResults").asInt()).as(name + " is not created").isEqualTo(0);
        assertThat(findUser("besideloop").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
    }

    @Test
    public void wa_referenceToItself() throws Exception {
        JsonNode ops = bulk(gina(), createGroupOp("self", "Loop Self", "bulkId:self"), createUserOp("besideself", "besideselfloop", ""));

        assertEntries(ops, "self 409", "besideself 201");
        assertThat(findGroup("Loop Self").path("totalResults").asInt()).as("group is not created").isEqualTo(0);
        assertThat(findUser("besideselfloop").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
    }

    @Test
    public void x_referenceLoopReachesTheLimitBeforeAnythingRuns() throws Exception {
        JsonNode ops = bulkWithLimit(gina(), 2, createUserOp("ahead", "aheadofloop", ""),
                createGroupOp("la", "Limit Loop A", "bulkId:lb"), createGroupOp("lb", "Limit Loop B", "bulkId:la"));

        assertEntries(ops, "la 409", "lb 409");
        assertThat(findUser("aheadofloop").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void y_dependentOfKnownFailureThroughChain() throws Exception {
        String malformed = "{\"method\":\"POST\",\"path\":\"/Groups\",\"bulkId\":\"ca\"}";

        JsonNode ops = bulk(gina(), malformed, createGroupOp("cb", "Chain B", "bulkId:ca"),
                createGroupOp("cc", "Chain C", "bulkId:cb"), createUserOp("cd", "besidechain", ""));

        assertEntries(ops, "ca 400", "cb 400", "cc 400", "cd 201");
        assertThat(ops.get(1).path("response").path("scimType").asText()).as("cb error").isEqualTo("invalidValue");
        assertThat(ops.get(2).path("response").path("scimType").asText()).as("cc error").isEqualTo("invalidValue");
        assertThat(findGroup("Chain B").path("totalResults").asInt()).as("Chain B is not created").isEqualTo(0);
        assertThat(findGroup("Chain C").path("totalResults").asInt()).as("Chain C is not created").isEqualTo(0);
        assertThat(findUser("besidechain").path("totalResults").asInt()).as("user is stored").isEqualTo(1);

        // Each of the three counts as its own error, so together they reach a limit of three before anything runs.
        ops = bulkWithLimit(gina(), 3, createUserOp("ce", "aheadofchain", ""), malformed,
                createGroupOp("cb", "Chain B", "bulkId:ca"), createGroupOp("cc", "Chain C", "bulkId:cb"));

        assertEntries(ops, "ca 400", "cb 400", "cc 400");
        assertThat(findUser("aheadofchain").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void z_dependentOfRuntimeFailure() throws Exception {
        createUser("\"userName\":\"takenname\"");

        JsonNode ops = bulkWithLimit(gina(), 2, createUserOp("dup", "takenname", ""),
                createGroupOp("dg", "Dependent Group", "bulkId:dup"), createUserOp("after", "afterdependent", ""));

        assertEntries(ops, "dup 409", "dg 400");
        assertThat(ops.get(1).path("response").path("scimType").asText()).as("dg error").isEqualTo("invalidValue");
        assertThat(findGroup("Dependent Group").path("totalResults").asInt()).as("group is not created").isEqualTo(0);
        assertThat(findUser("afterdependent").path("totalResults").asInt()).as("not reached").isEqualTo(0);
    }

    @Test
    public void za_repeatedBulkIdRefusesTheRequest() throws Exception {
        Result res = post(url("/Bulk"), emma(), "{\"schemas\":[\"" + BULK_SCHEMA + "\"],\"Operations\":["
                + createUserOp("same", "repeatedone", "") + "," + createUserOp("same", "repeatedtwo", "") + "]}");

        assertThat(res.status).as("bulk request").isEqualTo(HttpStatus.SC_CONFLICT);
        assertThat(findUser("repeatedone").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
        assertThat(findUser("repeatedtwo").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void zb_everyOperationIsProcessedWithoutALimit() throws Exception {
        String keptUrl = createUser("\"userName\":\"keptwithoutlimit\"");
        String refusedDelete = changeOp("DELETE", keptUrl, null);

        JsonNode ops = bulk(emma(), refusedDelete, refusedDelete, refusedDelete, refusedDelete, refusedDelete,
                refusedDelete, createUserOp("last", "aftersixfailures", ""));

        assertThat(ops.size()).as("seven entries").isEqualTo(7);
        for (int i = 0; i < 6; i++)
            assertThat(ops.get(i).path("status").asText()).as("delete " + i + " status").isEqualTo("403");
        assertThat(ops.get(6).path("status").asText()).as("create status").isEqualTo("201");
        assertThat(findUser("aftersixfailures").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
    }

    @Test
    public void zc_serverCapStopsPartWay() throws Exception {
        assertThat(cmgr.getBulkMaxErrors()).as("scim.bulk.max.errors as shipped").isEqualTo(0);
        String keptUrl = createUser("\"userName\":\"keptundercap\"");
        String refusedDelete = changeOp("DELETE", keptUrl, null);
        createUser("\"userName\":\"takenundercap\"");
        try {
            // The cap alone: it counts failures at run time only, and stops the request part-way.
            cmgr.setBulkMaxErrors(2);
            JsonNode ops = bulk(emma(), createUserOp("c1", "capfirst", ""), refusedDelete,
                    createUserOp("d1", "takenundercap", ""), createUserOp("d2", "takenundercap", ""),
                    createUserOp("c2", "caplast", ""));
            assertThat(ops.size()).as("entries under a cap of two").isEqualTo(4);
            assertThat(ops.get(0).path("status").asText()).as("create status").isEqualTo("201");
            assertThat(ops.get(1).path("status").asText()).as("delete status").isEqualTo("403");
            assertThat(ops.get(2).path("status").asText()).as("first conflict status").isEqualTo("409");
            assertThat(ops.get(3).path("status").asText()).as("second conflict status").isEqualTo("409");
            assertThat(findUser("capfirst").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
            assertThat(findUser("caplast").path("totalResults").asInt()).as("not reached").isEqualTo(0);

            // A failure known before anything runs does not count toward the cap, so the cap never leaves nothing run.
            cmgr.setBulkMaxErrors(1);
            ops = bulk(emma(), refusedDelete, createUserOp("c8", "capafterrefusal", ""));
            assertThat(ops.size()).as("entries under a cap of one with one refusal").isEqualTo(2);
            assertThat(ops.get(0).path("status").asText()).as("delete status").isEqualTo("403");
            assertThat(ops.get(1).path("status").asText()).as("create status").isEqualTo("201");
            assertThat(findUser("capafterrefusal").path("totalResults").asInt()).as("user is stored").isEqualTo(1);

            // The cap is lower than the client's limit: the cap stops the request.
            ops = bulkWithLimit(emma(), 3, createUserOp("c3", "caplowerfirst", ""),
                    createUserOp("d3", "takenundercap", ""), createUserOp("c4", "caplowerlast", ""));
            assertThat(ops.size()).as("entries under a cap of one and a limit of three").isEqualTo(2);
            assertThat(ops.get(1).path("status").asText()).as("conflict status").isEqualTo("409");
            assertThat(findUser("caplowerfirst").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
            assertThat(findUser("caplowerlast").path("totalResults").asInt()).as("not reached").isEqualTo(0);

            // The client's limit is lower than the cap: the client's limit stops the request.
            cmgr.setBulkMaxErrors(3);
            ops = bulkWithLimit(emma(), 2, createUserOp("c5", "limitlowerfirst", ""), refusedDelete,
                    createUserOp("c6", "takenundercap", ""), createUserOp("c7", "limitlowerlast", ""));
            assertThat(ops.size()).as("entries under a cap of three and a limit of two").isEqualTo(3);
            assertThat(ops.get(2).path("bulkId").asText()).isEqualTo("c6");
            assertThat(ops.get(2).path("status").asText()).as("conflict status").isEqualTo("409");
            assertThat(findUser("limitlowerfirst").path("totalResults").asInt()).as("user is stored").isEqualTo(1);
            assertThat(findUser("limitlowerlast").path("totalResults").asInt()).as("not reached").isEqualTo(0);
        } finally {
            cmgr.setBulkMaxErrors(0);
        }
    }

    @Test
    public void zd_pathReferenceToCreatedResource() throws Exception {
        String emmaId = findUser("emma").path("Resources").get(0).path("id").asText();
        String edgarId = findUser("edgar").path("Resources").get(0).path("id").asText();

        // The first change is sent ahead of the create it refers to.
        JsonNode ops = bulk(gina(), addMemberByPathOp("/Groups/bulkId:g1", emmaId), createGroupOp("g1", "Open Path Group"),
                addMemberByPathOp("/Groups/bulkId:g1", edgarId));

        assertEntries(ops, " 200", "g1 201", " 200");
        JsonNode group = findGroup("Open Path Group").path("Resources").get(0);
        assertThat(ops.get(0).path("location").asText()).as("patch location").endsWith("/Groups/" + group.path("id").asText());
        assertThat(group.path("members").size()).as("members").isEqualTo(2);

        ops = bulk(gina(), createGroupOp("g2", "Open Short Lived"),
                "{\"method\":\"PUT\",\"path\":\"/Groups/bulkId:g2\",\"data\":{\"schemas\":[\"" + GROUP_SCHEMA
                        + "\"],\"displayName\":\"Open Replaced\"}}",
                "{\"method\":\"DELETE\",\"path\":\"/Groups/bulkId:g2\"}");

        assertEntries(ops, "g2 201", " 200", " 204");
        assertThat(findGroup("Open Short Lived").path("totalResults").asInt()).as("replaced").isEqualTo(0);
        assertThat(findGroup("Open Replaced").path("totalResults").asInt()).as("removed").isEqualTo(0);
    }

    @Test
    public void ze_pathReferenceIsCheckedAgainstTheCreatedResource() throws Exception {
        String emmaId = findUser("emma").path("Resources").get(0).path("id").asText();

        // Gina may change only the groups named Open. Whether the created group is one is known once it exists, so the
        // refusal is a failure at run time: it counts toward the limit and the operations ahead of it stay applied.
        JsonNode ops = bulkWithLimit(gina(), 1, createGroupOp("shut", "Closed Path Group"),
                addMemberByPathOp("/Groups/bulkId:shut", emmaId), createUserOp("past", "pastpathrefusal", ""));

        assertEntries(ops, "shut 201", " 403");
        JsonNode found = findGroup("Closed Path Group");
        assertThat(found.path("totalResults").asInt()).as("group stays created").isEqualTo(1);
        assertThat(found.path("Resources").get(0).path("members").size()).as("members").isEqualTo(0);
        assertThat(findUser("pastpathrefusal").path("totalResults").asInt()).as("not reached").isEqualTo(0);
    }

    @Test
    public void zf_pathReferenceRefusedByRightIsKnownBeforeAnythingRuns() throws Exception {
        // Emma may add users and nothing else, which is known without the created user.
        JsonNode ops = bulkWithLimit(emma(), 1, createUserOp("pu", "pathrefuser", ""),
                "{\"method\":\"DELETE\",\"path\":\"/Users/bulkId:pu\"}");

        assertEntries(ops, " 403");
        assertThat(findUser("pathrefuser").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }

    @Test
    public void zg_createIsCheckedAgainOnceItsReferenceIsResolved() throws Exception {
        // Max may add a group whose member is not the text of this reference, which holds once the reference is resolved.
        JsonNode ops = bulk(max(), createGroupOp("mg", "Matched Group", "bulkId:mu"), createUserOp("mu", "matcheduser", ""));

        assertEntries(ops, "mg 201", "mu 201");
        String userId = findUser("matcheduser").path("Resources").get(0).path("id").asText();
        JsonNode members = findGroup("Matched Group").path("Resources").get(0).path("members");
        assertThat(members.size()).as("members").isEqualTo(1);
        assertThat(members.get(0).path("value").asText()).as("member").isEqualTo(userId);
    }

    @Test
    public void zh_createIsRefusedOnceItsReferenceIsResolved() throws Exception {
        // Nora may add a group only with the member fixed-member. Whether the created user is that member is known
        // once it exists, so the refusal is a failure at run time and the user created ahead of it stays.
        JsonNode ops = bulkWithLimit(nora(), 1, createUserOp("nu", "narrowuser", ""),
                createGroupOp("ng", "Narrow Group", "bulkId:nu"), createUserOp("nv", "narrowafter", ""));

        assertEntries(ops, "nu 201", "ng 403");
        assertThat(findUser("narrowuser").path("totalResults").asInt()).as("user stays created").isEqualTo(1);
        assertThat(findGroup("Narrow Group").path("totalResults").asInt()).as("group is not created").isEqualTo(0);
        assertThat(findUser("narrowafter").path("totalResults").asInt()).as("not reached").isEqualTo(0);

        // Without a reference the same rule is decided before anything runs.
        ops = bulkWithLimit(nora(), 1, createUserOp("nw", "narrowcontrol", ""),
                createGroupOp("nh", "Narrow Control", "some-other-member"));

        assertEntries(ops, "nh 403");
        assertThat(findUser("narrowcontrol").path("totalResults").asInt()).as("nothing is created").isEqualTo(0);
    }
}
