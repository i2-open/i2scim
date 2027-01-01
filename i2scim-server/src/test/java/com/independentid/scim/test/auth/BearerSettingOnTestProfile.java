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

import java.util.Map;

/**
 * The same server as {@link BearerSettingOffTestProfile}, with the JWT setting on.
 */
public class BearerSettingOnTestProfile extends BearerSettingOffTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> cmap = super.getConfigOverrides();
        cmap.put("scim.security.authen.jwt", "true");
        return cmap;
    }

    @Override
    public String getConfigProfile() {
        return "BearerSettingOnTestProfile";
    }
}
