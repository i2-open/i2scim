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
package com.independentid.scim.test.mongo;

import com.independentid.scim.backend.mongo.MongoProvider;
import com.independentid.scim.test.misc.TestUtils;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusTestProfile;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mongo backend with events on, a log file, and a database address that holds the user name and password.
 */
public class MongoAddressLogTestProfile implements QuarkusTestProfile {

    static final String DB_USER = "loguser";
    static final String DB_PASSWORD = "Pw7d1fQ93x";

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> map = new HashMap<>();
        map.put("scim.prov.providerClass", MongoProvider.class.getName());
        map.put("scim.prov.mongo.dbname", "addressLogSCIM");
        map.put("scim.root.dir", ".");
        map.put("scim.security.enable", "false");
        map.put("scim.event.enable", "true");
        map.put("scim.signals.enable", "true");
        map.put("scim.signals.test", "true");
        map.put("scim.signals.ssf.configFile", tempFile("SsfConfig", ".json"));
        map.put("quarkus.mongodb.devservices.enabled", "false");
        map.put("quarkus.log.category.\"com.independentid\".level", "DEBUG");
        map.put("quarkus.log.file.enable", "true");
        map.put("quarkus.log.file.level", "DEBUG");
        map.put("quarkus.log.file.path", tempFile("MongoAddress", ".log"));
        return map;
    }

    private static String tempFile(String prefix, String suffix) {
        try {
            File file = File.createTempFile(prefix, suffix);
            file.deleteOnExit();
            return file.toString();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public List<TestResourceEntry> testResources() {
        return List.of(new TestResourceEntry(MongoWithLogin.class));
    }

    @Override
    public String getConfigProfile() {
        return "MongoAddressLogTestProfile";
    }

    /**
     * A Mongo server that requires a login.
     */
    public static class MongoWithLogin implements QuarkusTestResourceLifecycleManager {

        private GenericContainer<?> mongo;

        @Override
        public Map<String, String> start() {
            mongo = new GenericContainer<>(TestUtils.MONGO_TEST_IMAGE)
                    .withEnv("MONGO_INITDB_ROOT_USERNAME", DB_USER)
                    .withEnv("MONGO_INITDB_ROOT_PASSWORD", DB_PASSWORD)
                    .withExposedPorts(27017)
                    // The image starts once to create the user, then again to serve.
                    .waitingFor(Wait.forLogMessage("(?i).*waiting for connections.*", 2));
            mongo.start();
            return Map.of("scim.prov.mongo.uri", "mongodb://" + DB_USER + ":" + DB_PASSWORD + "@"
                    + mongo.getHost() + ":" + mongo.getMappedPort(27017) + "/?authSource=admin");
        }

        @Override
        public void stop() {
            if (mongo != null)
                mongo.stop();
        }
    }
}
