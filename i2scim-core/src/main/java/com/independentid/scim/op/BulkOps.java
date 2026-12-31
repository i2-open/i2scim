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
package com.independentid.scim.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.independentid.scim.core.err.ConflictException;
import com.independentid.scim.core.err.ForbiddenException;
import com.independentid.scim.core.err.InvalidValueException;
import com.independentid.scim.core.err.ScimException;
import com.independentid.scim.core.err.TooLargeException;
import com.independentid.scim.core.err.UnauthorizedException;
import com.independentid.scim.protocol.BulkResponse;
import com.independentid.scim.protocol.RequestCtx;
import com.independentid.scim.protocol.ScimParams;
import com.independentid.scim.schema.SchemaException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;

/**
 * @author pjdhunt
 *
 */
public class BulkOps extends Operation implements IBulkIdResolver {

	private final static Logger logger = LoggerFactory.getLogger(BulkOps.class);

	private static final long serialVersionUID = 794465867214870343L;
	public static final String FAIL_ON_ERRORS = "failOnErrors";
	public static final String PREFIX_BULKID = "bulkid:";
	public static final String PARAM_BULKID = "bulkId"; // RFC 7644 Section 3.7
	private static final String PARAM_BULKID_LEGACY = "bulkid";
	public static final String PARAM_METHOD = "method";
	public static final String PARAM_PATH = "path";
	public static final String PARAM_DATA = "data";
	public static final String PARAM_VERSION = "version";
	public static final String PARAM_SEQNUM = "seq";
	public static final String PARAM_ACCEPTDATE = "accptd";
	public static final String PARAM_TRANID = "tid";

	protected final ArrayList<Operation> ops;
	protected final HashMap<String, Operation> bulkMap;
	protected final HashMap<Operation, List<String>> bulkValMap;
	
	protected int opCompleted = 0, opFailed = 0, opRequested = 0;
	protected int failOnErrors = 0;


	public BulkOps(HttpServletRequest req, HttpServletResponse resp) {
		super (req,resp);
		this.ops = new ArrayList<>();
		this.bulkMap = new HashMap<>();
		this.bulkValMap = new HashMap<>();

	}

	public BulkOps(JsonNode node, RequestCtx ctx) {
		super(ctx, 0);

		this.node = node;
		this.ops = new ArrayList<>();
		this.bulkMap = new HashMap<>();
		this.bulkValMap = new HashMap<>();

	}

	@Override
	protected void doPreOperation() {
		parseRequestUrl();
		if (opState == OpState.invalid)
			return;
		parseRequestBody();
		if (opState == OpState.invalid)
			return;
		parseJson(node);

	}

	/**
	 * RFC 7644 §3.7 names the bulk request schema {@link ScimParams#SCHEMA_API_BulkRequest}; the legacy
	 * {@link ScimParams#SCHEMA_API_BulkRequest_Legacy} URN is accepted for backward compatibility.
	 */
	private static boolean isBulkRequestSchema(String schema) {
		return schema.equalsIgnoreCase(ScimParams.SCHEMA_API_BulkRequest)
				|| schema.equalsIgnoreCase(ScimParams.SCHEMA_API_BulkRequest_Legacy);
	}

	public void parseJson(JsonNode node) {
		JsonNode snode = node.get(ScimParams.ATTR_SCHEMAS);
		if (snode == null) {
			setCompletionError(new SchemaException("JSON is missing 'schemas' attribute."));
			return;
		}

		boolean invalidSchema = true;
		if (snode.isArray()) {
			Iterator<JsonNode> jiter = snode.elements();
			while (jiter.hasNext() && invalidSchema) {
				JsonNode anode = jiter.next();
				if (isBulkRequestSchema(anode.asText()))
					invalidSchema = false;
			}
		} else if (isBulkRequestSchema(snode.asText()))
			invalidSchema = false;
	
		if (invalidSchema) {
			setCompletionError(new SchemaException(
					"Expecting JSON with schemas attribute of: "
							+ ScimParams.SCHEMA_API_BulkRequest));
			return;
		}

		this.failOnErrors = configMgr.getBulkMaxErrors();
		JsonNode fnode = node.get(FAIL_ON_ERRORS);
		if (fnode != null) {
			this.failOnErrors = fnode.asInt();
		}
			
		JsonNode opsnode = node.get(ScimParams.ATTR_PATCH_OPS);
		if (opsnode == null) {
			setCompletionError(new SchemaException("Missing 'Operations' attribute array."));
			return;
		}
		if (!opsnode.isArray()) {
			setCompletionError(new SchemaException("Expecting 'Operations' to be an array."));
			return;
		}
	
		int requestNum = 0;
		int maxOps = configMgr.getBulkMaxOps();
		Iterator<JsonNode> oiter = opsnode.elements();
		while (oiter.hasNext()) {
			JsonNode oper = oiter.next();
			requestNum++;
			if (requestNum > maxOps) {
				setCompletionError(new TooLargeException(
						"Bulk request exceeds server maximum operations of "
								+ maxOps));
				return;
			}

			Operation op;
			try {
				op = parseOperation(oper,this,requestNum, false);
			} catch (ScimException e) {
				// RFC 7644 Section 3.7.3: a malformed operation fails on its own; the others are still processed.
				op = new InvalidBulkOperation(oper, requestNum, e);
			} catch (RuntimeException e) {
				logger.warn("Unable to parse bulk operation " + requestNum + ": " + e, e);
				op = new InvalidBulkOperation(oper, requestNum, new InvalidValueException(
						"Unable to parse bulk operation: " + e.getClass().getSimpleName()));
			}

			this.ops.add(op); // add to the list of operations

			// For async bulk requests, set txn with operation index per draft-ietf-scim-events
			if (this.isAsyncRequest() && this.getTxnId() != null) {
				String opTxn = this.getTxnId() + ":" + (requestNum - 1); // Zero-based index
				op.setTxnId(opTxn);
				op.setAsyncRequest(true);
			}

			String bulkId = op.getBulkId();
			if (bulkId != null) {
				// Check if this is a repeat bulkId
				if (this.bulkMap.containsKey(bulkId)) {
					setCompletionError(new ConflictException("Detected repeated bulkId "
							+ bulkId + " at operation number " + requestNum));
					return;
				}
				this.bulkMap.put(bulkId, op);
			}
	
			List<String> bulkVals = op.getBulkIdsRequired();
			if (bulkVals != null && bulkVals.size() > 0) {
				this.bulkValMap.put(op, bulkVals);
			}
		}
	
		this.opRequested = this.ops.size();

		try {
			validateBulkIds();
		} catch (ScimException e) {
			setCompletionError(e);
			return;
		}


		JsonNode feNode = node.get(FAIL_ON_ERRORS);
		if (feNode != null) {
			if (!feNode.isInt()) {
				setCompletionError(new SchemaException(
						"Expecting 'failOnErrors' to be an integer value."));
				return;
			}
			this.failOnErrors = feNode.asInt();
		}
	}

	/**
	 * Gives each operation the caller of this request and the access rules that apply to it.
	 */
	public void initAccess() {
		for (int i = 0; i < this.ops.size(); i++) {
			RequestCtx opCtx = this.ops.get(i).getRequestCtx();
			if (opCtx != null) // null when the operation could not be parsed
				opCtx.initFromBulk(getRequestCtx(), i);
		}
	}

	/**
	 * This routine checks if b depends on a. The assumption is that a already
	 * depends on b
	 * 
	 * @param a Scim operation A.
	 * @param b Scim operation B.
	 * @throws ScimException Exception thrown if a circular/conflict reference is detected.
	 */
	protected void checkCircular(Operation a, Operation b) throws ScimException {
		// We know a references b. Does b reference a?

		List<String> vals = this.bulkValMap.get(b);
		if (vals == null)
			return;
		for (String bvalue : vals) {
			// Check that there is an operation that defines the value
			if (this.bulkMap.containsKey(bvalue)) {
				Operation op = this.bulkMap.get(bvalue);
				if (op == a)
					throw new ConflictException(
							"Operation references non-existend bulkId: "
									+ bvalue);
			}

		}
	}

	protected void validateBulkIds() throws ScimException {

		// First, check that every value specified has a corresponding bulkdId
		// transtraction

		for (Operation op : this.bulkValMap.keySet()) {
			List<String> vals = this.bulkValMap.get(op);
			if (vals == null)
				continue;
			for (String bvalue : vals) {
				// Check that there is an operation that defines the value
				if (!this.bulkMap.containsKey(bvalue))
					throw new ConflictException(
							"Operation references non-existend bulkId: "
									+ bvalue);

				// Check for a circular reference
				Operation bop = this.bulkMap.get(bvalue);
				checkCircular(op, bop);
				// Add the prerequisite operation to the current operation
				op.addPrerequisiteOperation(bop);

			}
		}
		
	}

	/**
	 * @param bulkOpNode An element of the bulk request "Operations" array.
	 * @return The operation's bulkId node (also accepting the legacy lower-case "bulkid"), or null.
	 */
	public static JsonNode getBulkIdNode(JsonNode bulkOpNode) {
		JsonNode item = bulkOpNode.get(PARAM_BULKID);
		return (item != null) ? item : bulkOpNode.get(PARAM_BULKID_LEGACY);
	}

	public static Operation parseOperation(
			JsonNode bulkOpNode, BulkOps parent, int requestNum, boolean isReplicOp) throws ScimException {
		if (schemaManager == null) {
			logger.info("Schema manager was NULL attempting to fix...");
			schemaManager = configMgr.getSchemaManager();
			if (schemaManager == null)
				logger.error("SchemaManager is still NULL");
		}
		RequestCtx octx = new RequestCtx(bulkOpNode, schemaManager, isReplicOp);

		// The transaction id is an i2scim extension (used for replication); when absent, the generated id is kept.
		JsonNode item = bulkOpNode.get(BulkOps.PARAM_TRANID);
		if (item != null)
			octx.setTranId(item.asText());

		// The request context has already validated (and normalized) the method.
		String method = octx.getBulkMethod();

		item = bulkOpNode.get(PARAM_DATA);
		if (item == null) {
			if (!method.equals(Operation.Bulk_Method_DELETE))
				throw new SchemaException(
						"Bulk request for POST/PUT/PATCH missing required attribute 'data'.");
		}

		Operation op = null;
		switch (method) {
		case Operation.Bulk_Method_POST:
			op = new CreateOp(item, octx, parent, requestNum);
			break;
		case Operation.Bulk_Method_PUT:
			op = new PutOp(item, octx, parent, requestNum);
			break;
		case Operation.Bulk_Method_PATCH:
			op = new PatchOp(item, octx, parent, requestNum);
			break;
		case Operation.Bulk_Method_DELETE:
			op = new DeleteOp(octx, parent, requestNum);
		}

		return op;
	}

	/*
	 * (non-Javadoc)
	 * 
	 * @see
	 * com.independentid.scim.op.IBulkIdResolver#translateId(java.lang.String)
	 */
	@Override
	public String translateId(String bulkId) {
		if (bulkId == null)
			return null;

		String id;
		if (bulkId.toLowerCase().startsWith(PREFIX_BULKID))
			id = bulkId.substring(7);
		else
			return bulkId;
		Operation op = this.bulkMap.get(id);
		return (op == null) ? null : op.getResourceId();
	}

	/*
	 * (non-Javadoc)
	 * 
	 * @see
	 * com.independentid.scim.op.IBulkIdResolver#translateRef(java.lang.String)
	 */
	@Override
	public String translateRef(String bulkId) {
		if (bulkId == null)
			return null;

		String id;
		if (bulkId.toLowerCase().startsWith(PREFIX_BULKID))
			id = bulkId.substring(7);
		else
			return bulkId;
		Operation op = this.bulkMap.get(id);
		return (op == null) ? null : op.getLocation();
	}

	/*
	 * (non-Javadoc)
	 * 
	 * @see com.independentid.scim.op.Operation#doOperation()
	 */
	@Override
	protected void doOperation() {
		int batchExecNum = 0;
		BulkResponse bulkResponse = new BulkResponse(getRequestCtx());
		if (logger.isDebugEnabled()) {
			logger.debug("Processing BATCH request with "+this.ops.size()+" operations.");
		}
		// Every operation is checked before the first one runs. When the operations refused by an access rule are enough
		// to reach the error limit, none of the others is run or reported.
		List<Operation> refused = new ArrayList<>();
		boolean canRun = false;
		for (Operation op : this.ops) {
			op.prepare();
			if (isRefused(op))
				refused.add(op);
			else if (!(op instanceof InvalidBulkOperation))
				canRun = true;
		}
		// With no operation it may perform, an anonymous request is asked to authenticate as a whole.
		if (!canRun && !refused.isEmpty() && getRequestCtx().isAnonymous()) {
			setCompletionError(new UnauthorizedException("No operation in the request is allowed without authentication."));
			return;
		}
		boolean limitReached = this.failOnErrors > 0 && refused.size() >= this.failOnErrors;

		for (Operation op : limitReached ? refused : this.ops) {
			if (!op.isDone()) {
				OpStat stat = op.getStats();
				stat.setBulkExecNumber(batchExecNum++);
				resolveBulkIds(op);
				op.compute();
			}

			bulkResponse.addOpResp(op);
			if (isFailed(op))
				this.opFailed++;
			else
				this.opCompleted++;
			if (!limitReached && this.failOnErrors > 0 && this.opFailed >= this.failOnErrors)
				break; // stop processing as we have had too many errors
		}
		this.scimresp = bulkResponse;
		
		if (logger.isDebugEnabled()) {
			String buf = "Bulk Ops Requesed: " + this.opRequested +
					", Completed: " + this.opCompleted +
					", Failed: " + this.opFailed;
			logger.debug(buf);
			logger.debug("=========End BATCH Request==========");
		}
	}

	/**
	 * Replaces each reference to a bulkId in the data of an operation with the identifier of the resource created by the
	 * operation that defined it. An operation with a reference that has no identifier is marked in error.
	 */
	private void resolveBulkIds(Operation op) {
		if (op.isError() || op.node == null)
			return;
		try {
			if (replaceBulkIds(op.node))
				op.prepareAgain();
		} catch (InvalidValueException e) {
			op.setCompletionError(e);
		}
	}

	private boolean replaceBulkIds(JsonNode data) throws InvalidValueException {
		boolean replaced = false;
		if (data instanceof ObjectNode) {
			ObjectNode object = (ObjectNode) data;
			List<String> names = new ArrayList<>();
			object.fieldNames().forEachRemaining(names::add);
			for (String name : names) {
				JsonNode value = object.get(name);
				if (isBulkIdReference(value)) {
					object.put(name, resolveBulkId(value.asText()));
					replaced = true;
				} else
					replaced |= replaceBulkIds(value);
			}
		} else if (data instanceof ArrayNode) {
			ArrayNode array = (ArrayNode) data;
			for (int i = 0; i < array.size(); i++) {
				JsonNode value = array.get(i);
				if (isBulkIdReference(value)) {
					array.set(i, TextNode.valueOf(resolveBulkId(value.asText())));
					replaced = true;
				} else
					replaced |= replaceBulkIds(value);
			}
		}
		return replaced;
	}

	private static boolean isBulkIdReference(JsonNode value) {
		return value.isTextual() && value.asText().toLowerCase().startsWith(PREFIX_BULKID);
	}

	private String resolveBulkId(String reference) throws InvalidValueException {
		Operation defining = this.bulkMap.get(reference.substring(PREFIX_BULKID.length()));
		String id = (defining == null || isFailed(defining)) ? null : defining.getResourceId();
		if (id == null)
			throw new InvalidValueException("BulkId could not be resolved due to prior error.");
		return id;
	}

	/**
	 * A backend may report a failure, such as a uniqueness conflict, as a response with an error status.
	 */
	private static boolean isFailed(Operation op) {
		return op.isError() || (op.getScimResponse() != null && op.getScimResponse().getStatus() >= 400);
	}

	private static boolean isRefused(Operation op) {
		Exception e = op.getCompletionException();
		return e instanceof ForbiddenException || e instanceof UnauthorizedException;
	}

	/**
	 * Placeholder for a bulk operation that could not be parsed. It reports its error in the BulkResponse without
	 * affecting the other operations in the request.
	 */
	static class InvalidBulkOperation extends Operation {
		private static final long serialVersionUID = 1L;
		private final String method;
		private final String bulkId;

		InvalidBulkOperation(JsonNode bulkOpNode, int requestNum, ScimException e) {
			super((RequestCtx) null, requestNum);
			JsonNode item = bulkOpNode == null ? null : bulkOpNode.get(PARAM_METHOD);
			this.method = (item == null || !item.isTextual()) ? null : item.asText().toUpperCase();
			item = bulkOpNode == null ? null : getBulkIdNode(bulkOpNode);
			this.bulkId = (item == null || !item.isTextual()) ? null : item.asText();
			setCompletionError(e);
		}

		@Override
		public String getBulkId() {
			return this.bulkId;
		}

		@Override
		public String getBulkMethod() {
			return this.method;
		}
	}

}
