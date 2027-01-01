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
import com.independentid.scim.security.AccessManager;
import com.independentid.scim.serializer.JsonUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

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
	private boolean accessInitialized = false;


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
	
			List<String> references = new ArrayList<>();
			collectReferences(op.node, references);
			String pathReference = pathReferenceOf(op);
			if (pathReference != null && !references.contains(pathReference))
				references.add(pathReference);
			if (!references.isEmpty())
				this.bulkValMap.put(op, references);
		}
	
		this.opRequested = this.ops.size();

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
		this.accessInitialized = true;
		for (int i = 0; i < this.ops.size(); i++) {
			RequestCtx opCtx = this.ops.get(i).getRequestCtx();
			if (opCtx != null) // null when the operation could not be parsed
				opCtx.initFromBulk(getRequestCtx(), i);
		}
	}

	/**
	 * Collects the names of the bulkIds that the data of an operation refers to.
	 */
	private static void collectReferences(JsonNode data, List<String> names) {
		if (data == null)
			return;
		if (isBulkIdReference(data)) {
			String name = referenceName(data.asText());
			if (!names.contains(name))
				names.add(name);
		} else if (data.isContainerNode())
			for (JsonNode value : data)
				collectReferences(value, names);
	}

	/**
	 * @return The names, in lower case, of the attributes in the data of an operation that hold a reference to a bulkId.
	 * An attribute of a schema extension is named without the extension.
	 */
	private static Set<String> attributesHoldingReferences(JsonNode data) {
		Set<String> names = new HashSet<>();
		if (!(data instanceof ObjectNode))
			return names;
		for (String name : JsonUtil.fieldNames((ObjectNode) data)) {
			JsonNode value = data.get(name);
			List<String> references = new ArrayList<>();
			collectReferences(value, references);
			if (references.isEmpty())
				continue;
			if (name.contains(":") && value instanceof ObjectNode)
				names.addAll(attributesHoldingReferences(value));
			else
				names.add(name.toLowerCase());
		}
		return names;
	}

	/**
	 * @return The names of the bulkIds an operation refers to; empty when it refers to none.
	 */
	private List<String> referencesOf(Operation op) {
		List<String> names = this.bulkValMap.get(op);
		return names == null ? List.of() : names;
	}

	/**
	 * Orders the operations so that no reference points forward (RFC 7644 Section 3.7 allows reordering). The order sent
	 * is kept, except that an operation another one refers to is moved to just ahead of the first that refers to it when
	 * it would otherwise come later.
	 */
	private List<Operation> inRunOrder() {
		List<Operation> ordered = new ArrayList<>(this.ops.size());
		Set<Operation> placed = new HashSet<>();
		for (Operation op : this.ops)
			place(op, ordered, placed);
		return ordered;
	}

	/**
	 * Finds the operations that can be seen to fail before any of them runs: one that is malformed, that the caller's
	 * access rules refuse, that refers to a bulkId no operation defines or one whose operation creates no resource, that is part of a reference loop, or that
	 * refers to an operation which is itself such a failure. Each is left with its own error.
	 * @param runOrder The operations, each after those it refers to.
	 */
	private Set<Operation> findKnownFailures(List<Operation> runOrder) {
		Set<Operation> inLoop = inReferenceLoops();
		Set<Operation> knownFailures = new HashSet<>();
		Set<Operation> failedByLoop = new HashSet<>();
		for (Operation op : runOrder) {
			if (!op.isError())
				for (String name : referencesOf(op))
					if (!this.bulkMap.containsKey(name)) {
						op.setCompletionError(new InvalidValueException(
								"Operation refers to a bulkId that no operation of the request defines: " + name));
						break;
					} else if (createsNoResource(this.bulkMap.get(name))) {
						op.setCompletionError(new InvalidValueException(
								"Operation refers to a bulkId whose operation creates no resource: " + name));
						break;
					}
			if (!op.isError() && inLoop.contains(op)) {
				op.setCompletionError(new ConflictException("Operation is part of a reference loop of bulkIds."));
				failedByLoop.add(op);
			}
			if (!op.isError()) {
				op.setPendingBulkReferences(attributesHoldingReferences(op.node));
				op.prepare();
			}
			if (!op.isError())
				for (String name : referencesOf(op)) {
					Operation defining = this.bulkMap.get(name);
					if (!knownFailures.contains(defining))
						continue;
					if (failedByLoop.contains(defining)) {
						op.setCompletionError(new ConflictException(
								"Operation refers to a bulkId that is part of a reference loop: " + name));
						failedByLoop.add(op);
					} else
						op.setCompletionError(new InvalidValueException(
								"Operation refers to a bulkId whose operation failed: " + name));
					break;
				}
			if (op.isError())
				knownFailures.add(op);
		}
		return knownFailures;
	}

	/**
	 * @return The operations that refer to themselves, directly or through other operations.
	 */
	private Set<Operation> inReferenceLoops() {
		Set<Operation> members = new HashSet<>();
		for (Operation op : this.bulkValMap.keySet()) {
			if (op.getBulkId() == null)
				continue; // no operation can refer to it
			Set<Operation> seen = new HashSet<>();
			ArrayDeque<Operation> pending = new ArrayDeque<>();
			pending.push(op);
			while (!pending.isEmpty() && !members.contains(op))
				for (String name : referencesOf(pending.pop())) {
					Operation defining = this.bulkMap.get(name);
					if (defining == op)
						members.add(op);
					else if (defining != null && seen.add(defining))
						pending.push(defining);
				}
		}
		return members;
	}

	private void place(Operation op, List<Operation> ordered, Set<Operation> placed) {
		if (!placed.add(op))
			return;
		for (String name : referencesOf(op)) {
			Operation defining = this.bulkMap.get(name);
			if (defining != null)
				place(defining, ordered, placed);
		}
		ordered.add(op);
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

		if (!bulkId.toLowerCase().startsWith(PREFIX_BULKID))
			return bulkId;
		String id = referenceName(bulkId);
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

		if (!bulkId.toLowerCase().startsWith(PREFIX_BULKID))
			return bulkId;
		String id = referenceName(bulkId);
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
		// Every operation is checked before the first one runs (docs/adr/0002). When the client sent failOnErrors and the
		// failures known at this point reach it, none of the others is run or reported.
		List<Operation> runOrder = inRunOrder();
		Set<Operation> knownFailures = findKnownFailures(runOrder);
		boolean refused = false;
		for (Operation op : knownFailures)
			refused |= isRefused(op);
		// With no operation it may perform, an anonymous request is asked to authenticate as a whole.
		if (knownFailures.size() == this.ops.size() && refused && getRequestCtx().isAnonymous()) {
			setCompletionError(new UnauthorizedException("No operation in the request is allowed without authentication."));
			return;
		}
		boolean nothingRuns = this.failOnErrors > 0 && knownFailures.size() >= this.failOnErrors;
		// The server's cap stops a request part-way once that many operations have failed at run time. A failure known
		// before anything runs does not count toward it, so the cap never leaves a request with nothing run.
		int cap = configMgr.getBulkMaxErrors();
		int runtimeFailures = 0;

		List<Operation> reported = new ArrayList<>();
		for (Operation op : runOrder) {
			if (nothingRuns && !knownFailures.contains(op))
				continue;
			if (!op.isDone()) {
				OpStat stat = op.getStats();
				stat.setBulkExecNumber(batchExecNum++);
				resolveBulkIds(op);
				op.compute();
			}

			reported.add(op);
			if (isFailed(op)) {
				this.opFailed++;
				if (!knownFailures.contains(op))
					runtimeFailures++;
			} else
				this.opCompleted++;
			if (nothingRuns)
				continue;
			// Every known failure counts toward the client's failOnErrors from the start, wherever it is in the request.
			if (this.failOnErrors > 0 && knownFailures.size() + runtimeFailures >= this.failOnErrors) {
				for (Operation failure : runOrder)
					if (knownFailures.contains(failure) && !reported.contains(failure)) {
						reported.add(failure);
						this.opFailed++;
					}
				break;
			}
			if (cap > 0 && runtimeFailures >= cap)
				break; // stop processing as we have had too many errors
		}
		// Entries are listed in the order the client sent the operations.
		reported.sort(Comparator.comparingInt(Operation::getBulkOpNumber));
		for (Operation op : reported)
			bulkResponse.addOpResp(op);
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
	 * @return The name of the bulkId that the path of an operation refers to, as in /Groups/bulkId:g1, or null.
	 */
	private static String pathReferenceOf(Operation op) {
		RequestCtx opCtx = op.getRequestCtx();
		String pathId = opCtx == null ? null : opCtx.getPathId();
		if (pathId == null || !pathId.toLowerCase().startsWith(PREFIX_BULKID))
			return null;
		return referenceName(pathId);
	}

	/**
	 * Replaces each reference to a bulkId, in the data or the path of an operation, with the identifier of the resource
	 * created by the operation that defined it, then checks the operation again now that what it refers to is known.
	 * An operation with a reference that has no identifier is marked in error.
	 */
	private void resolveBulkIds(Operation op) {
		if (op.isError())
			return;
		try {
			boolean resolved = op.node != null && replaceBulkIds(op.node);
			String pathReference = pathReferenceOf(op);
			if (pathReference != null) {
				RequestCtx opCtx = op.getRequestCtx();
				opCtx.setPathId(resolveBulkId(opCtx.getPathId()));
				// The access rules of the operation are those of the resource it is now known to address.
				if (this.accessInitialized)
					opCtx.initFromBulk(getRequestCtx(), op.getBulkOpNumber() - 1);
				resolved = true;
			}
			if (!resolved)
				return;
			op.clearPendingBulkReferences();
			op.prepareAgain();
			if (pathReference != null && !op.isError())
				AccessManager.checkResolvedTarget(op, this.bulkMap.get(pathReference).getTransactionResource());
		} catch (InvalidValueException e) {
			op.setCompletionError(e);
		}
	}

	private boolean replaceBulkIds(JsonNode data) throws InvalidValueException {
		boolean replaced = false;
		if (data instanceof ObjectNode) {
			ObjectNode object = (ObjectNode) data;
			for (String name : JsonUtil.fieldNames(object)) {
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

	/**
	 * @param reference A Bulk reference, of the form bulkId:name.
	 * @return The name of the bulkId it refers to.
	 */
	private static String referenceName(String reference) {
		return reference.substring(PREFIX_BULKID.length());
	}

	private static boolean isBulkIdReference(JsonNode value) {
		return value.isTextual() && value.asText().toLowerCase().startsWith(PREFIX_BULKID);
	}

	private String resolveBulkId(String reference) throws InvalidValueException {
		Operation defining = this.bulkMap.get(referenceName(reference));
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

	/**
	 * A Bulk reference stands for the resource its defining operation creates. A PUT, PATCH or DELETE creates none.
	 */
	private static boolean createsNoResource(Operation defining) {
		return defining instanceof PutOp || defining instanceof PatchOp || defining instanceof DeleteOp;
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
