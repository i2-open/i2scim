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

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.independentid.scim.backend.BackendHandler;
import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.core.err.InternalException;
import com.independentid.scim.core.err.InvalidSyntaxException;
import com.independentid.scim.core.err.InvalidValueException;
import com.independentid.scim.core.err.ScimException;
import com.independentid.scim.events.EventManager;
import com.independentid.scim.plugin.PluginHandler;
import com.independentid.scim.protocol.ListResponse;
import com.independentid.scim.protocol.RequestCtx;
import com.independentid.scim.protocol.ResourceResponse;
import com.independentid.scim.protocol.ScimResponse;
import com.independentid.scim.resource.ScimResource;
import com.independentid.scim.schema.ResourceType;
import com.independentid.scim.schema.SchemaManager;
import com.independentid.scim.serializer.JsonUtil;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RecursiveAction;

/**
 * Defines a basic SCIM operation. This class is intended to be extended by each of the various SCIM operations (create,
 * put, delete, patch, get, search, bulk)
 * @author pjdhunt
 */

public class Operation extends RecursiveAction {
    private final static Logger logger = LoggerFactory.getLogger(Operation.class);

    /**
     *
     */
    private static final long serialVersionUID = 1L;

    public final static String Bulk_Method_POST = "POST";
    public final static String Bulk_Method_PUT = "PUT";
    public final static String Bulk_Method_PATCH = "PATCH";
    public final static String Bulk_Method_DELETE = "DELETE";

    protected final long tCreate = System.nanoTime();

    public final static String SCIM_OP_ATTR = "SCIM_OP";

    public enum OpState {pending, preOp, executing, postOp, done, invalid, fatal}

    protected OpState opState;
    private OpState finalState = OpState.pending;
    private final OpStat stats; //Used for tracking operation nos and timing

    HttpServletRequest req;

    HttpServletResponse resp;

    static ConfigMgr configMgr;

    static SchemaManager schemaManager;

    static BackendHandler backendHandler;

    static PluginHandler pluginHandler;

    protected RequestCtx ctx;
    //protected Date start = new Date();

    //protected Date end = null;
    private Exception err = null;
    ScimResponse scimresp = null;
    protected JsonNode node;
    protected ScimResource newResource = null;
    protected List<String> bulkList = null;
    protected int bulkOpNumber = 0;

    protected String bulkExecNumber = null;
    protected ArrayList<Operation> predicateOps;

    // Async request support - transaction ID for event correlation
    private String txnId = null;
    private boolean asyncRequest = false;

    // The attributes whose value awaits a bulkId yet to be resolved, see setPendingBulkReferences().
    private Set<String> pendingBulkReferences = Set.of();
    // True once the request has been parsed and checked, see prepare().
    private boolean prepared = false;

    public static void initialize(ConfigMgr configMgr) {
        Operation.configMgr = configMgr;
        Operation.schemaManager = configMgr.getSchemaManager();
        if (Operation.schemaManager == null)
            logger.error("SchemaManager was NULL during operation initialize!");
        else {
            logger.info("SchemaManager located.");
        }
        Operation.backendHandler = configMgr.getBackendHandler();
        Operation.pluginHandler = configMgr.getPluginHandler();
    }


    /**
     * Constructor for a SCIM operation. Typically used in bulk requests.
     *
     * @param ctx        The RequestCtx
     * @param requestNum To be used for tracking bulkId request numbers in a series (TBI)
     */
    public Operation(RequestCtx ctx, int requestNum) {
        this.stats = new OpStat(requestNum); // Start collecting stats as part of a bulk request.
        this.opState = OpState.pending;
        this.ctx = ctx;
        this.req = null;
        this.resp = null;

        this.bulkOpNumber = requestNum;
        this.predicateOps = new ArrayList<>();

    }

    public Operation() {
        this.stats = new OpStat(); // Collect stats as part of a normal single request operation
        this.opState = OpState.pending;

        this.predicateOps = new ArrayList<>();

    }

    /**
     * Constructor for a SCIM operation.
     * @param req  The HttpServletRequest
     * @param resp The HttpServiceResponse
     */
    public Operation(HttpServletRequest req, HttpServletResponse resp) {
        this.stats = new OpStat(); // Collect stats as part of a normal single request operation
        this.opState = OpState.pending;

        this.req = req;
        this.resp = resp;

        //this.handler = handler;
        this.predicateOps = new ArrayList<>();

    }

    /**
     * This method is used to parse SCIM command from the URL component, (as apposed to {@link #parseRequestBody()}.
     */
    protected void parseRequestUrl() {

        try {
            // CHeck if RequestCtx is already defined
            if (req == null)
                return;  // Ctx was provided via constructor!
            this.ctx = (RequestCtx) req.getAttribute(RequestCtx.REQUEST_ATTRIBUTE);
            if (this.ctx == null)  // If RequestCtx wasn't created by the filter, do it now
                this.ctx = new RequestCtx(req, resp, schemaManager);
        } catch (ScimException e) {
            // The URL/query parameters were rejected (e.g. invalidFilter, invalidValue): report the client error as is.
            setInvalidRequest(e);
        }
        if (this.opState != OpState.invalid &&
                ctx.getResourceContainer() == null)
            ctx.setResourceContainer("/");

        req.setAttribute(SCIM_OP_ATTR, this);
    }

    /**
     * For requests that use the HTTP Payload, this routine will load the inputstream and parse as JsonNode. Upon
     * successful completion, the attribute Operation#node contains the JsonNode representation of the request body.
     */
    protected void parseRequestBody() {

        if (node == null) { // This request began with the {HttpServletRequest constructor
            try {
                ServletInputStream input = getRequest().getInputStream();
                if (input == null) {
                    logger.info("Missing body for SCIM Create request received");
                    setInvalidRequest(new InvalidSyntaxException(
                            "Request body missing or empty."));
                    return;
                }
                node = JsonUtil.getJsonTree(input);
                input.close();
            } catch (IOException e) {
                setInvalidRequest(new InvalidSyntaxException(
                        "Unable to parse request body (JSON format body expected)."));
                return;
            }
            if (node == null || node.isMissingNode())
                setInvalidRequest(new InvalidSyntaxException("Request body missing or empty."));
        }
    }

    /**
     * Processes the input JsonNode and translates it into the appropriate SCIM request structures in order to make a
     * call to the backend.
     * @param node The HTTP request payload that has been parsed as JsonNode
     */
    protected void parseJson(JsonNode node) {
    }

    /**
     * @return The current runnable execution state. Valid states are 'pending', 'preOp', 'executing', 'postOp', 'done',
     * 'invalid', 'fatal'
     */
    public OpState getStatus() {
        return this.opState;
    }

    public boolean isRunning() {
        return (this.opState == OpState.preOp ||
                this.opState == OpState.executing ||
                this.opState == OpState.postOp);
    }

    /**
     * @return Returns the last successful execution state
     */
    public OpState getFinalStatus() {
        return this.finalState;
    }

    /**
     * @return The original HttpServletRequest object
     */
    public HttpServletRequest getRequest() {
        return this.req;
    }

    public String getBulkId() {
        if (this.ctx == null) return null;
        return this.ctx.getBulkId();
    }

    /**
     * @return The HTTP method of this operation when it is part of a SCIM Bulk request, otherwise null.
     */
    public String getBulkMethod() {
        if (this.ctx == null) return null;
        return this.ctx.getBulkMethod();
    }


    /**
     * @return The HttpServletResponse object
     */
    public HttpServletResponse getResponse() {
        return this.resp;
    }

    public ScimResponse getScimResponse() {
        return this.isError() ? null : this.scimresp;
    }

    public boolean opDone() {
        return (isError() || opState.equals(OpState.done) || opState.equals(OpState.fatal));
    }

    /**
     * @return Returns the RequestCtx which represents the parsed SCIM request URL and params
     */
    public RequestCtx getRequestCtx() {
        return this.ctx;
    }

    /**
     * Convenience method that creates a new generator for the current SCIM server
     * @param compact Indicates whether results should be compact or pretty form
     * @return A JsonGenerator object used to create a Json structure
     * @throws IOException due to error writing JSON response to {@link HttpServletResponse}
     */
    protected JsonGenerator getGenerator(boolean compact) throws IOException {
        if (resp == null)
            return null;
        return JsonUtil.getGenerator(resp.getWriter(), compact);
    }

    /**
     * @return Returns the request ResourceType based on the endpoint of the request or null.
     */
    public ResourceType getResourceType() {
        return schemaManager.getResourceTypeByPath(ctx.getResourceContainer());
    }

    /**
     * @return The transaction ID for async event correlation, or null if not set
     */
    public String getTxnId() {
        return this.txnId;
    }

    /**
     * Sets the transaction ID for async event correlation.
     * Also updates the RequestCtx transaction ID.
     * @param txn The transaction ID to set
     */
    public void setTxnId(String txn) {
        this.txnId = txn;
        if (this.ctx != null) {
            this.ctx.setTranId(txn);
        }
    }

    /**
     * Checks if this is an asynchronous request by looking for the Prefer: respond-async header
     * @return true if the request has Prefer: respond-async header
     */
    public boolean isAsyncRequest() {
        if (this.req == null) {
            return this.asyncRequest; // Bulk operations set this explicitly
        }
        String preferHeader = this.req.getHeader("Prefer");
        return preferHeader != null && preferHeader.toLowerCase().contains("respond-async");
    }

    /**
     * Sets the async request flag. Used primarily for bulk operations.
     * @param async true if this should be treated as an async request
     */
    public void setAsyncRequest(boolean async) {
        this.asyncRequest = async;
    }

    /**
     * Automatically generates the appropriate response (success or failure) and adds it to the current JsonGenerator.
     * The caller will eventually need to flush and close the generator.
     * @param gen A JsonGenerator object enabled to write the response in JSON formm
     * @throws IOException due to error writing JSON response with {@link JsonGenerator}.
     */
    public void doResponse(JsonGenerator gen) throws IOException {
        if (isError()) {
            doFailure(gen);
        } else
            doSuccess(gen);
    }


    /**
     * This will add this operation's success response to the current JsonGenerator. The caller will eventually need to
     * flush and close the generator.
     * @param gen JsonGenerator object
     * @throws IOException due to error writing JSON response with {@link JsonGenerator}.
     */
    public void doSuccess(JsonGenerator gen) throws IOException {

        this.scimresp.serialize(gen, ctx);
    }

    /**
     * This will add this operation's failure response to the current JsonGenerator. The caller will eventually need to
     * flush and close the generator.
     * @param gen JsonGenerator object
     * @throws IOException due to error writing JSON response with {@link JsonGenerator}.
     */
    public void doFailure(JsonGenerator gen) throws IOException {
        if (this.err instanceof ScimException) {
            ScimException se = (ScimException) this.err;
            se.serialize(gen, resp);
        } else {
            // This should not happen?
            logger.error("Unexpected error in result was not of type ScimException: " + this.err.getMessage(), this.err);
            doErrorResp(gen);
        }
    }


    private void doErrorResp(JsonGenerator gen) {
        try {
            ScimResponse sresp = new ScimResponse(ScimResponse.ST_INTERNAL, "Internal error processing request.", null);
            sresp.serialize(gen, null, false);
            if (this.resp != null)
                this.resp.setStatus(sresp.getStatus());
        } catch (IOException e) {
            logger.error("Error generating SCIM response.", e);
            this.err = e;
        }
    }

    protected void doOperation() throws ScimException {
    }

    /**
     * doPreOperation can be called to prepare the transaction. It can be used to parse the request using injected beans
     * which may not be available within the request constructor. It also executes in the context of the Transaction
     * thread processor rather than the servlet thread.
     */
    protected void doPreOperation() {
        parseRequestUrl();


    }

    protected void doPostOperation() {

    }

    /**
     * @return true if this request completed with an error.
     */
    public boolean isError() {
        return (this.err != null);
    }

    public void setCompletionError(Exception e) {
        this.err = e;
        this.opState = OpState.fatal;
    }

    /**
     * Records a client-input error detected while parsing or validating the request. Unlike
     * {@link #setCompletionError(Exception)}, the operation state becomes {@link OpState#invalid} so that
     * pre-operation guards stop any further parsing of the request.
     * @param e The SCIM error describing the invalid request (normally a 400 class error).
     */
    protected void setInvalidRequest(ScimException e) {
        this.err = e;
        this.opState = OpState.invalid;
    }

    /**
     * Maps an unexpected runtime failure to a SCIM error according to the lifecycle phase in which it occurred.
     * @param phase The operation state at the time of failure.
     * @param e The unexpected exception.
     * @return A 400 {@link InvalidValueException} if the request was still being parsed or validated, otherwise a 500
     * {@link InternalException}.
     */
    static ScimException mapUnexpectedFailure(OpState phase, RuntimeException e) {
        switch (phase) {
            case pending:
            case preOp:
            case invalid:
                logger.warn("Request rejected: unable to parse or validate request: " + e, e);
                return new InvalidValueException("Unable to parse or validate request: " + e.getClass().getSimpleName());
            default:
                logger.error("Unexpected error processing request: " + e.getMessage(), e);
                return new InternalException("Internal error processing request.");
        }
    }

    public Exception getCompletionException() {
        return this.err;
    }

    /**
     * This method is used to handle Bulk Request transaction co-ordination and is called by {@link
     * Operation#compute()}.
     */
    protected void doPredicateOperations() {
        if (this.predicateOps == null ||
                this.predicateOps.size() == 0) return;

        int execNum = this.stats.getBulkExecNumber();
        for (Operation op : this.predicateOps) {
            if (!op.isDone()) {
                OpStat ostat = op.getStats();
                ostat.setBulkExecNumber(execNum);
                execNum++;
                op.compute();
            }
            if (op.isError() || op.getLocation() == null)
                this.setCompletionError(new InvalidValueException("BulkId could not be resolved due to prior error."));
            this.stats.setBulkExecNumber(execNum);
        }
    }

    public void prepareTestOp() {
        doPreOperation();  // initialize data structures
    }

    /**
     * Parses the request and runs the pre-operation plugins, which include the access checks, without performing the
     * operation. A Bulk request calls this for each of its operations before it runs the first one. Otherwise it is
     * part of {@link #compute()}, which does not repeat it.
     */
    void prepare() {
        if (this.prepared || this.isError())
            return;
        this.prepared = true;
        this.opState = OpState.preOp;
        try {
            if (logger.isTraceEnabled())
                logger.trace("Start operation pre-proccesing ["
                        + getClass().getSimpleName() + "]");
            doPreOperation();

            //Now that operation should be fully parsed, run the plugins (unless the request was rejected).
            if (pluginHandler != null && !this.isError()) {
                try {
                    pluginHandler.doPreOperations(this);
                } catch (ScimException e) {
                    e.printStackTrace();
                }
            }
        } catch (RuntimeException e) {
            // An unexpected failure while parsing or validating the request is a client error.
            this.finalState = this.opState;
            this.err = mapUnexpectedFailure(this.opState, e);
            this.opState = OpState.fatal;
        }
    }

    /**
     * Used by a Bulk request before the first check of an operation, to name the attributes of its data that hold a
     * reference to a bulkId. Their values are not known until the reference is resolved.
     * @param attributeNames The names, in lower case, of the top-level attributes holding a reference.
     */
    void setPendingBulkReferences(Set<String> attributeNames) {
        this.pendingBulkReferences = attributeNames;
    }

    void clearPendingBulkReferences() {
        this.pendingBulkReferences = Set.of();
    }

    /**
     * @return The names, in lower case, of the attributes whose value awaits a bulkId that is yet to be resolved. Empty
     * outside a Bulk request and once the references are resolved.
     */
    public Set<String> getPendingBulkReferences() {
        return this.pendingBulkReferences;
    }

    /**
     * Parses and checks the request again after its data was changed.
     */
    void prepareAgain() {
        this.prepared = false;
        prepare();
    }

    /**
     * This method is called by the thread pool to invoke the transaction lifecycle. Do not override this class!
     * <p>
     * The order of execution is: 1 doPredicateOperations - invokes any bulk requests that must occur before the current
     * operation. 2 doPreOperations - do any transaction preparation operations (e.g. such as request parsing) 3
     * doOperation - perform the actual request (e.g. by calling the backendhandler) 4 doPostOperation - do any post
     * transaction operations (usually none) 5 record completion status Note that if an error occurs at step 2, steps 3
     * and 4 are skipped. If step 3 errors, postOp will still run.
     */
    public void compute() {

        try {

            if (this.predicateOps.size() > 0)
                doPredicateOperations();

            if (this.isError() && !this.prepared)
                return; // Nothing to do, parsing error

            // Check that predicate oeprations have completed. If not, wait.
			/*
			if (this.predicateOps != null) {
				while (this.predicateOps.size() > 0) {
					Iterator<Operation> oiter = this.predicateOps.iterator();
					while (oiter.hasNext()) {
						Operation pop = oiter.next();
						if (pop.isCompletedAbnormally()) {
							this.setCompletionError(new ScimException(
									"Was unable to execute due to bulkId dependence."
											+ pop.getBulkId()));
							return;
						}
						if (!pop.isDone())
							try {
								pop.wait(100);
							} catch (InterruptedException e) {
								// ignore
							}
						else {
							oiter.remove(); // The operation is done so nothing
											// to wait for.
						}
					}
				}
			}
			*/

            prepare();

            this.finalState = this.opState;
            if (!this.isError()) {

                this.opState = OpState.executing;
                if (logger.isTraceEnabled())
                    logger.trace("Starting operation ["
                            + getClass().getSimpleName() + "]");
                doOperation();

                this.finalState = this.opState;

                this.opState = OpState.postOp;
                if (logger.isTraceEnabled())
                    logger.trace("Start operation post-proccesing ["
                            + getClass().getSimpleName() + "]");

                if (pluginHandler != null) {
                    try {
                        pluginHandler.doPostOperations(this);
                    } catch (ScimException e) {
                        e.printStackTrace();
                    }
                }
                doPostOperation();


            }
        } catch (ScimException e) {
            this.finalState = this.opState;
            this.opState = OpState.fatal;
            this.err = e;
        } catch (RuntimeException e) {
            // Safety net: an unexpected failure must still produce a SCIM error response rather than escaping to the
            // container. Failures while parsing/validating the request are client errors; anything later is internal.
            this.finalState = this.opState;
            this.err = mapUnexpectedFailure(this.opState, e);
            this.opState = OpState.fatal;
        }
        // Mark the request completed.
        this.stats.completeOp(isError());
        if (logger.isDebugEnabled()) {
            logger.debug(this.toString());
            logger.debug("Op Stats: " + this.stats);
        }

        EventManager.getInstance().publishEvent(this);
    }

    public String getLogMessage() {
        if (ctx != null) {
            SecurityIdentity identity = ctx.getSecSubject();
            HttpServletRequest req = ctx.getHttpServletRequest();
            String tranId = ctx.getTranId();
            String subj = "";
            if (identity != null)
                subj = " " + identity;
            String path = ctx.getPath();
            if (newResource != null) {
                //This is used to indicate URL for created resource
                path = newResource.getMeta().getLocation();
            }
            if (req != null)
                return "[" + req.getRemoteAddr() + subj + "] "
                        + " Tx:" + ((tranId != null) ? tranId : "NULL") + " "
                        + req.getMethod() + " "
                        + path;
            return "[<INTERNAL>" + subj + "] Tx:" + ((tranId != null) ? tranId : "NULL") + " "
                    + this.getClass().getSimpleName() + " " + path;
        }

        return "<Missing context>";

    }

    public String toString() {
        return "Op: " + this.getClass().getSimpleName() +
                ", State: " + this.opState + ", " + stats.getStartDateStr();
    }

    public String getResourceId() {
        if (isError()) return null;
        if (isDone()) {

            if (this.scimresp == null)
                return null;
            if (this instanceof DeleteOp)
                return ctx.getPathId();
            if (this.scimresp instanceof ListResponse) {
                ListResponse lresp = (ListResponse) this.scimresp;
                return lresp.getId();
            } else if (this.scimresp instanceof ResourceResponse) {
                ResourceResponse rresp = (ResourceResponse) this.scimresp;
                return rresp.getId();
            }
        }
        if (this.newResource != null)
            return this.newResource.getId();
        return null;
    }

    public String getLocation() {
        if (isError()) return null;
        if (isDone()) {
            if (this.scimresp == null)
                return null;
            if (this.scimresp instanceof ListResponse) {
                ListResponse lresp = (ListResponse) this.scimresp;
                return lresp.getLocation();
            }
        }

        return null;
    }

    public ScimResource getTransactionResource() {
        return this.newResource;
    }

    public boolean hasBulkIdValues() {
        // Does this operation have a body? (e.g. not for delete)
        if (this.newResource == null)
            return false;

        if (this.bulkList != null)
            return (this.bulkList.size() > 0);

        // First time run?  Process and obtain the bulkIds (which are stored in bulkList)
        getBulkIdsRequired();

        if (this.bulkList != null)
            return (this.bulkList.size() > 0);

        return false;
    }

    public List<String> getBulkIdsRequired() {
        if (this.newResource == null)
            return null;

        if (this.bulkList != null)
            return this.bulkList;
        this.bulkList = new ArrayList<>();

        this.newResource.getBulkIdsRequired(this.bulkList);
        return this.bulkList;
    }

    public int getBulkOpNumber() {
        return this.bulkOpNumber;
    }

    /**
     * Adds an operation which must be completed before the current operation may proceed. Usually these are operations
     * for which the current operation has bulkId values that must be resolved. When set, the current operation will
     * check the prerequisite operation to see if it is complete. If not complete, the current operation will call the
     * pre-req operation first during the compute/doOperation phase.
     * @param op The SCIM operation (bulk) to be executed prior to the current operation.
     * @throws ScimException is thrown if an operation is added to a non-bulk operation entity.
     */
    public synchronized void addPrerequisiteOperation(Operation op) throws ScimException {
        // This should not happen. Only happens if a bulk op invokes the wrong operation constructor.
        if (this.predicateOps == null)
            throw new ScimException("Unexpected dependend operation detected for non-bulk operation.");

        this.predicateOps.add(op);
    }

    /**
     * Tests whether the current operation depends on the operation supplied (is a predicate).
     * @param op An Operation value that should execute before the current one.
     * @return True if the operation is defined as a predicate operation.
     * @throws ScimException is thrown if the current operation is not part of a bulk request set of operations
     */
    public boolean isChildOperation(Operation op) throws ScimException {
        // This should not happen. Only happens if a bulk op invokes the wrong
        // operation constructor.
        if (this.predicateOps == null)
            throw new ScimException(
                    "Unexpected dependend operation detected for non-bulk operation.");
        return this.predicateOps.contains(op);
    }

    public OpStat getStats() {
        return this.stats;
    }

    public String getScimType() {
        String classname = this.getClass().getSimpleName();
        switch (this.getClass().getSimpleName()) {
            case "CreateOp":
                return "ADD";
            case "DeleteOp":
                return "DEL";
            case "PutOp":
                return "PUT";
            case "PatchOp":
                return "PAT";
        }
        return null;
    }

}
