/*
 * Copyright 2021.  Independent Identity Incorporated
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
package com.independentid.scim.schema;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.independentid.scim.protocol.RequestCtx;
import com.independentid.scim.serializer.JsonUtil;
import com.independentid.scim.serializer.ScimSerializer;

import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

/*
 * Attributes defines the set of attributes for a SCIM <code>Schema</code> object
 *
 */
public class Attribute implements ScimSerializer, Comparable<Attribute> {

    public final static String TYPE_String = "string";
    public final static String TYPE_Date = "datetime";
    public final static String TYPE_Boolean = "boolean";
    public final static String TYPE_Decimal = "decimal";
    public final static String TYPE_Integer = "integer";
    public final static String TYPE_Complex = "complex";
    public final static String TYPE_Reference = "reference";
    public final static String TYPE_Binary = "binary";

    public final static String MUTABILITY_readWrite = "readWrite";
    public final static String MUTABILITY_writeOnly = "writeOnly";
    public final static String MUTABILITY_readOnly = "readOnly";
    public final static String MUTABILITY_immutable = "immutable";

    public final static String RETURNED_default = "default";
    public final static String RETURNED_always = "always";
    public final static String RETURNED_request = "request";
    public final static String RETURNED_never = "never";

    public final static String UNIQUE_none = "none";
    public final static String UNIQUE_server = "server";
    public final static String UNIQUE_global = "global";

    private String schema;

    private String path;

    private String name;

    private String description;

    private boolean caseExact;

    private String mutability;

    private String uniqueness;

    private ArrayList<String> canonicalValues;

    private ArrayList<String> referenceTypes;

    private final TreeMap<String, Attribute> subAttributes;

    private String returned;

    private boolean required;

    private boolean multiValued;

    private String type;

    private Attribute parent;

    public Attribute() {
        this.subAttributes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    }

    public Attribute(String name) {
        this.subAttributes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        this.name = name;
        setPath(null, name);
    }

    public Attribute(JsonNode node) throws SchemaException {
        this(node, null);
    }

    public Attribute(JsonNode node, Attribute parent) throws SchemaException {
        this.subAttributes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        this.parent = parent;
        this.parseJson(node);
    }

    public String getName() {
        return this.name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return this.description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean getCaseExact() {
        return this.caseExact;
    }

    public void setCaseExact(boolean caseExact) {
        this.caseExact = caseExact;
    }

    public String getMutability() {
        return this.mutability;
    }

    public void setMutability(String mutability) {
        this.mutability = mutability;
    }

    public Attribute getParent() {
        return this.parent;
    }

    public boolean isChild() {
        return (this.parent != null);
    }

    /**
     * @param test A condition on an attribute
     * @return true when the condition holds for this attribute or for one of the attributes it is nested in.
     */
    public boolean isSelfOrParent(Predicate<Attribute> test) {
        for (Attribute a = this; a != null; a = a.getParent())
            if (test.test(a))
                return true;
        return false;
    }

    public String getUniqueness() {
        return this.uniqueness;
    }

    public void setUniqueness(String uniqueness) {
        this.uniqueness = uniqueness;
    }

    public Map<String, Attribute> getSubAttributesMap() {
        return this.subAttributes;
    }

    public Attribute getSubAttribute(String name) {
        return this.subAttributes.get(name);
    }

    public void setSubAttribute(Attribute subattribute) {
        this.subAttributes.put(subattribute.getName(), subattribute);
    }

    public String getReturned() {
        return this.returned;
    }

    /**
     * Based on the request context {@link RequestCtx} and {@link #getReturned()}, checks if an Attribute value should
     * be returned.
     * @param ctx A RequestCtx object containing values for requested and excluded attributes per SCIM request line
     * @return true if the attribute should be returned to the SCIM client.
     */
    public boolean isReturnable(RequestCtx ctx) {
        if (ctx == null) {
    		/*
    		switch (this.getReturned()) {
    			case Attribute.RETURNED_default:
    			case Attribute.RETURNED_always:
        			return true;
        		case Attribute.RETURNED_never:
        		case Attribute.RETURNED_request:
        			// is only returned when specifically requested
        			return false;
    		}
    		 */
            // If no RequestCtx, this is an internal call. Always return all values!
            return true;
        }

        // added logic to account for parent requested (which would then enable default returns of sub attrs)
        boolean parentRequested = (this.getParent() != null && ctx.isAttrRequested(getParent()));

        boolean isReturnable = ctx.isAttrRequested(this) ||
                (parentRequested &&
                        (getReturned().equals(RETURNED_default) || getReturned().equals(RETURNED_always)));
        if (this.getSubAttributesMap().isEmpty())
            return isReturnable;

        if (ctx.isAttrExcluded(this))
            return false;
        if (isReturnable)
            return true;

        // Check if a sub-attribute is returnable
        boolean subreturn = false;
        Iterator<Attribute> sattrIter = this.getSubAttributesMap().values().iterator();
        while (!subreturn && sattrIter.hasNext()) {
            Attribute next = sattrIter.next();
            if (ctx.isAttrRequested(next))
                subreturn = true;
        }

        return subreturn;
    }

    /*
    public boolean isSubAttrReturnable(RequestCtx ctx) {
    	
    	return false;
    }*/

    public void setReturned(String returned) {
        this.returned = returned;
    }

    public boolean getRequired() {
        return this.required;
    }

    public void setRequired(boolean required) {
        this.required = required;
    }

    public boolean isMultiValued() {
        return this.multiValued;
    }

    public void setMultiValued(boolean multiValued) {
        this.multiValued = multiValued;
    }

    public String getType() {
        return this.type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public ArrayList<String> getCanonicalValues() {
        return this.canonicalValues;
    }

    public void setCanonicalValues(List<String> canonicalValues) {
        this.canonicalValues = new ArrayList<>(canonicalValues);
    }

    public ArrayList<String> getReferenceTypes() {
        return this.referenceTypes;
    }

    public void setReferenceTypes(List<String> types) {
        this.referenceTypes = new ArrayList<>(types);
    }

    public void setPath(String schema, String relPath) {
        this.schema = schema;

        if (relPath == null)
            this.path = this.name;
        else if (relPath.endsWith(this.name))
            this.path = relPath;
        else
            this.path = relPath + "." + this.name;

        if (this.subAttributes == null) return;

        for (String sname : this.subAttributes.keySet()) {
            Attribute attr = this.subAttributes.get(sname);
            attr.setPath(schema, this.path + "." + sname);
        }
    }

    /**
     * @return The schema URI part of the attribute path or null if undefined
     */
    public String getSchema() {
        return this.schema;
    }

    /**
     * @return The relative path (without schema) of the attribute
     */

    public String getRelativePath() {
        return this.path;
    }

    /**
     * @return Returns the full path of the attribute
     */
    public String getPath() {
        if (schema == null)
            return this.path;
        else
            return schema + ":" + this.path;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof Attribute)
            return getPath().equals(((Attribute) obj).getPath());
        return false;
    }

    @Override
    public int compareTo(Attribute attr) {

        return getPath().compareTo(attr.getPath());
    }

    @Override
    public int hashCode() {
        return getPath().hashCode();
    }

    @Override
    public void serialize(JsonGenerator gen, RequestCtx ctx) throws IOException {
        serialize(gen, ctx, false);
    }

    @Override
    public JsonNode toJsonNode() {
        ObjectNode node = JsonUtil.getMapper().createObjectNode();
        node.put("name", name);
        node.put("type", type);
        if (description != null)
            node.put("description", description);
        if (returned != null)
            node.put("returned", returned);
        if (mutability != null)
            node.put("mutability", mutability);
        if (type.equals(TYPE_String)) {
            node.put("caseExact", caseExact);
            if (uniqueness != null)
                node.put("uniqueness", uniqueness);
            if (canonicalValues != null && canonicalValues.size() > 0) {
                ArrayNode anode = node.putArray("canonicalValues");
                for (String val : canonicalValues)
                    anode.add(val);
            }
        }

        if (this.type.equals(TYPE_Reference) &&
                this.referenceTypes != null && this.referenceTypes.size() > 0) {
            ArrayNode array = node.putArray("referenceTypes");
            for (String val : this.referenceTypes)
                array.add(val);
        }

        node.put("multiValued", this.multiValued);
        node.put("required", this.required);

        if (this.subAttributes.size() > 0) {
            ArrayNode array = node.putArray("subAttributes");
            for (Attribute attr : this.subAttributes.values())
                array.add(attr.toJsonNode());
        }

        return node;
    }

    @Override
    public void serialize(JsonGenerator gen, RequestCtx ctx, boolean forHash) throws IOException {
        gen.writeStartObject();

        gen.writeStringField("name", this.name);

        gen.writeStringField("type", this.type);

        if (this.description != null) {
            gen.writeStringField("description", this.description);
        }

        if (this.returned != null)
            gen.writeStringField("returned", this.returned);

        if (this.mutability != null)
            gen.writeStringField("mutability", this.mutability);


        if (this.type.equals(TYPE_String)) {
            gen.writeBooleanField("caseExact", caseExact);

            if (this.uniqueness != null)
                gen.writeStringField("uniqueness", this.uniqueness);

            if (this.canonicalValues != null &&
                    this.canonicalValues.size() > 0) {
                gen.writeArrayFieldStart("canonicalValues");
                for (String value : this.canonicalValues) {
                    gen.writeString(value);
                }
                gen.writeEndArray();
            }
        }

        if (this.type.equals(TYPE_Reference)) {
            if (this.referenceTypes != null && this.referenceTypes.size() > 0) {
                gen.writeArrayFieldStart("referenceTypes");
                for (String value : this.referenceTypes) {
                    gen.writeString(value);
                }
                gen.writeEndArray();
            }
        }

        gen.writeBooleanField("multiValued", multiValued);

        gen.writeBooleanField("required", required);

        if (this.subAttributes.size() > 0) {
            gen.writeArrayFieldStart("subAttributes");
            for (Attribute attr : this.subAttributes.values()) {
                attr.serialize(gen, ctx, forHash);
            }
            gen.writeEndArray();

        }

        gen.writeEndObject();

    }

    @Override
    public void parseJson(JsonNode node) throws SchemaException {
        JsonNode item = node.get("name");
        if (item != null)
            this.name = item.asText();
        else
            throw new SchemaException("Attribute has no name\n"
                    + node);

        item = node.get("type");
        if (item == null)
            throw new SchemaException("Attribute " + this.name
                    + " has no type defined.");
        this.type = item.asText().toLowerCase();

        item = node.get("description");
        if (item != null)
            this.description = item.asText();

        item = node.get("mutability");
        if (item != null)
            this.mutability = item.asText();

        if (this.type.equals(TYPE_String)) {
            item = node.get("caseExact");
            if (item != null)
                this.caseExact = item.asBoolean(false);

            item = node.get("uniqueness");
            if (item != null)
                this.uniqueness = item.asText();

            item = node.get("canonicalValues");
            if (item != null) {
                this.canonicalValues = new ArrayList<>();
                Iterator<JsonNode> iter = item.elements();
                while (iter.hasNext()) {
                    JsonNode term = iter.next();
                    this.canonicalValues.add(term.asText());
                }
            }
        }

        if (this.type.equals(Attribute.TYPE_Reference)) {
            item = node.get("referenceTypes");
            this.referenceTypes = new ArrayList<>();
            if (item != null) {
                Iterator<JsonNode> iter = item.elements();
                while (iter.hasNext()) {
                    JsonNode term = iter.next();
                    this.referenceTypes.add(term.asText());
                }
            }

        }

        item = node.get("returned");
        if (item != null)
            this.returned = item.asText().toLowerCase();

        item = node.get("required");
        if (item != null)
            this.required = item.asBoolean();

        item = node.get("multiValued");
        if (item != null)
            this.multiValued = item.asBoolean();

        if (this.type.equals(TYPE_Complex)) {
            item = node.get("subAttributes");
            if (item != null) {
                // this should already be initialized!
                //this.subAttributes = new TreeMap<String, Attribute>(String.CASE_INSENSITIVE_ORDER);
                Iterator<JsonNode> iter = item.elements();
                while (iter.hasNext()) {
                    JsonNode snode = iter.next();
                    Attribute attr = new Attribute(snode, this);
                    String path = this.name + "." + attr.getName();

                    // The path for a sub attribute doesn't have URI.
                    attr.setPath(null, path);
                    this.subAttributes.put(attr.getName(), attr);
                }
            }
        }

    }

    public boolean isModifiable() {
        return (this.mutability.equalsIgnoreCase(MUTABILITY_readWrite)
                || this.mutability.equalsIgnoreCase(MUTABILITY_writeOnly));
    }

    public String toString() {
        return "Attribute: " + this.getRelativePath();
    }

}
