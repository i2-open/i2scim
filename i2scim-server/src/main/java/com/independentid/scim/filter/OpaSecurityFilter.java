/*
 * Copyright (c) 2021.  Independent Identity Incorporated
 * <P/>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <P/>
 *     http://www.apache.org/licenses/LICENSE-2.0
 * <P/>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.independentid.scim.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.core.err.InvalidSyntaxException;
import com.independentid.scim.core.err.ScimException;
import com.independentid.scim.protocol.RequestCtx;
import com.independentid.scim.protocol.ScimParams;
import com.independentid.scim.protocol.ScimResponse;
import com.independentid.scim.schema.SchemaManager;
import com.independentid.scim.security.AccessManager;
import com.independentid.scim.security.AciSet;
import com.independentid.scim.serializer.JsonUtil;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.servlet.*;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.HttpMethod;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.ParseException;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@WebFilter(filterName = "OpaFilter", urlPatterns = "/*")
public class OpaSecurityFilter implements Filter {
    private final static Logger logger = LoggerFactory.getLogger(OpaSecurityFilter.class);
    public final static String ACCESS_TYPE_OPA = "OPA";

    @Inject
    SchemaManager schemaManager;

    @Inject
    AccessManager accessManager;

    @Inject
    SecurityIdentity identity;

    @Inject
    ConfigMgr configMgr;



    boolean enabled = true;

    CloseableHttpClient opaClient = HttpClients.createDefault();

    /**
     * <p>
     * Called by the web container to indicate to a filter that it is being placed into service.
     * </p>
     *
     * <p>
     * The servlet container calls the init method exactly once after instantiating the filter. The init method must
     * complete successfully before the filter is asked to do any filtering work.
     * </p>
     *
     * <p>
     * The web container cannot place the filter into service if the init method either
     * </p>
     * <ol>
     * <li>Throws a ServletException
     * <li>Does not return within a time period defined by the web container
     * </ol>
     * @param filterConfig a <code>FilterConfig</code> object containing the filter's configuration and initialization
     *                     parameters
     * @throws ServletException if an exception has occurred that interferes with the filter's normal operation
     */
    public void init(FilterConfig filterConfig) throws ServletException {
        //System.err.println("SchemaManager is "+((schemaManager == null)?"NULL":"DEFINED"));
        if (!configMgr.isSecurityEnabled()) {
            enabled = false;
            logger.warn("OPAFilter - Security is disabled");
            return;
        }
        if (configMgr.getAciMode().equals(ACCESS_TYPE_OPA)) {
            logger.info("OPA Security Filter started.");
        } else
            enabled = false;
    }

    /**
     * The <code>doFilter</code> method of the Filter is called by the container each time a request/response pair is
     * passed through the chain due to a client request for a resource at the end of the chain. The FilterChain passed
     * in to this method allows the Filter to pass on the request and response to the next entity in the chain.
     *
     * <p>
     * A typical implementation of this method would follow the following pattern:
     * <ol>
     * <li>Examine the request
     * <li>Optionally wrap the request object with a custom implementation to filter content or headers for input
     * filtering
     * <li>Optionally wrap the response object with a custom implementation to filter content or headers for output
     * filtering
     * <li>
     * <ul>
     * <li><strong>Either</strong> invoke the next entity in the chain using the FilterChain object
     * (<code>chain.doFilter()</code>),
     * <li><strong>or</strong> not pass on the request/response pair to the next entity in the filter chain to block the
     * request processing
     * </ul>
     * <li>Directly set headers on the response after invocation of the next entity in the filter chain.
     * </ol>
     * @param request  the <code>ServletRequest</code> object contains the client's request
     * @param response the <code>ServletResponse</code> object contains the filter's response
     * @param chain    the <code>FilterChain</code> for invoking the next filter or the resource
     * @throws IOException      if an I/O related error has occurred during the processing
     * @throws ServletException if an exception occurs that interferes with the filter's normal operation
     * @see UnavailableException
     */
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {

        if (enabled) {
            logger.debug("OpaSecurityFilter called.");
            RequestCtx ctx = (RequestCtx) request.getAttribute(RequestCtx.REQUEST_ATTRIBUTE);
            if (ctx == null) {
                try {
                    ctx = new RequestCtx((HttpServletRequest) request, (HttpServletResponse) response, schemaManager);
                    ctx.setSecSubject(identity);
                    ScimSecurityFilter.assignOperationRights((HttpServletRequest) request,ctx);
                    request.setAttribute(RequestCtx.REQUEST_ATTRIBUTE, ctx);
                } catch (ScimException e) {
                    // The request itself is invalid (e.g. bad filter or parameter): reject it before authorization.
                    ScimSecurityFilter.sendScimError(response, e);
                    return;
                }
            }

            if (HttpMethod.POST.equals(((HttpServletRequest) request).getMethod())
                    && ScimParams.PATH_BULK.equals("/" + ctx.getResourceContainer())) {
                filterBulkRequest(ctx, (HttpServletRequest) request, (HttpServletResponse) response, chain);
                return;
            }

            try {
                String result = askPolicy(ctx);
                if (result != null) {
                    if (accessManager.filterRequestOpaAcis(ctx,result)) {
                        chain.doFilter(request,response);
                        return;
                    }
                    // Refused by policy: no further chain processing
                    if (identity.isAnonymous() || ctx.isAnonymous())
                        ((HttpServletResponse)response).setStatus(ScimResponse.ST_UNAUTHORIZED);
                    else
                        ((HttpServletResponse)response).setStatus(ScimResponse.ST_FORBIDDEN);
                    return;
                }
            } catch (IOException | ParseException e) {
                logger.error("Error calling OpenPolicyAgent: "+e.getMessage(),e);
                ((HttpServletResponse)response).setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                return;
            }


        }

        // security disabled, just carry on
        chain.doFilter(request,response);
    }

    /**
     * Asks the policy about a request.
     * @param ctx The context of the request, or of one operation of a Bulk request.
     * @return The answer, or null when the policy endpoint did not answer with status 200.
     * @throws IOException    if the policy endpoint could not be reached or gave an empty answer.
     * @throws ParseException if the answer could not be read.
     */
    private String askPolicy(RequestCtx ctx) throws IOException, ParseException {
        String input = ctx.toOpaInput();
        logger.debug("Calling OPA at: "+configMgr.getOpaUrl());
        logger.debug("input:\n" + input);
        HttpPost post = new HttpPost(configMgr.getOpaUrl());
        post.setEntity(new StringEntity(input, ContentType.APPLICATION_JSON));
        try (CloseableHttpResponse resp = opaClient.execute(post)) {
            if (resp.getCode() != HttpStatus.SC_OK) {
                EntityUtils.consume(resp.getEntity());
                return null;
            }
            HttpEntity entity = resp.getEntity();
            String result = (entity == null) ? "" : EntityUtils.toString(entity);
            if (result.isEmpty() || result.equals("{}"))
                throw new IOException("OPA may not be properly configured.");
            logger.debug("Result:\n"+result);
            return result;
        }
    }

    /**
     * Asks the policy about each operation of a Bulk request before the request runs, and passes the answers on with the
     * request. An operation the policy does not allow is left without access rules and is refused in its own entry.
     */
    private void filterBulkRequest(RequestCtx bulkCtx, HttpServletRequest request, HttpServletResponse response,
                                   FilterChain chain) throws IOException, ServletException {
        byte[] body;
        JsonNode operations;
        try {
            body = request.getInputStream().readAllBytes();
            operations = JsonUtil.getJsonTree(body).path(ScimParams.ATTR_PATCH_OPS);
        } catch (IOException e) {
            ScimSecurityFilter.sendScimError(response, new InvalidSyntaxException(
                    "Unable to parse request body (JSON format body expected)."));
            return;
        }

        // The Bulk request itself has no access rules: only its operations are decided on.
        bulkCtx.setAciSet(new AciSet(bulkCtx.getPath(), bulkCtx.getRight()));
        Map<Integer, AciSet> answers = new HashMap<>();
        bulkCtx.setBulkAccess(identity, (opCtx, index) -> answers.get(index));
        // A request with too many operations is refused as a whole when it is parsed, so the policy is not asked.
        if (operations.isArray() && operations.size() <= configMgr.getBulkMaxOps()) {
            try {
                for (int i = 0; i < operations.size(); i++) {
                    RequestCtx opCtx;
                    try {
                        opCtx = new RequestCtx(operations.get(i), schemaManager, false);
                    } catch (ScimException | RuntimeException e) {
                        continue; // a malformed operation is reported in its own entry when the request runs
                    }
                    opCtx.initFromBulk(bulkCtx, i);
                    String result = askPolicy(opCtx);
                    if (result != null && accessManager.filterRequestOpaAcis(opCtx, result))
                        answers.put(i, opCtx.getAcis());
                }
            } catch (IOException | ParseException e) {
                logger.error("Error calling OpenPolicyAgent: "+e.getMessage(),e);
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                return;
            }
        }
        chain.doFilter(new BufferedBodyRequest(request, body), response);
    }

    /** A request whose body has been read already and is served again from memory. */
    private static class BufferedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        BufferedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("The request body is read synchronously.");
                }
            };
        }
    }

    /**
     * <p>
     * Called by the web container to indicate to a filter that it is being taken out of service.
     * </p>
     *
     * <p>
     * This method is only called once all threads within the filter's doFilter method have exited or after a timeout
     * period has passed. After the web container calls this method, it will not call the doFilter method again on this
     * instance of the filter.
     * </p>
     *
     * <p>
     * This method gives the filter an opportunity to clean up any resources that are being held (for example, memory,
     * file handles, threads) and make sure that any persistent state is synchronized with the filter's current state in
     * memory.
     * </p>
     */
    @Override
    public void destroy() {
        Filter.super.destroy();
    }
}
