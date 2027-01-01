/*
 * Copyright (c) 2021.
 *
 * Confidential and Proprietary
 *
 * This unpublished source code may not be distributed outside
 * “Independent Identity Org”. without express written permission of
 * Phillip Hunt.
 *
 * People at companies that have signed necessary non-disclosure
 * agreements may only distribute to others in the company that are
 * bound by the same confidentiality agreement and distribution is
 * subject to the terms of such agreement.
 */

package com.independentid.signals;

import com.fasterxml.jackson.databind.JsonNode;
import com.independentid.scim.backend.BackendException;
import com.independentid.scim.backend.BackendHandler;
import com.independentid.scim.core.ConfigMgr;
import com.independentid.scim.core.FifoCache;
import com.independentid.scim.core.InjectionManager;
import com.independentid.scim.core.PoolManager;
import com.independentid.scim.events.IEventHandler;
import com.independentid.scim.op.Operation;
import com.independentid.scim.protocol.RequestCtx;
import com.independentid.scim.resource.ScimResource;
import com.independentid.scim.schema.SchemaManager;
import com.independentid.set.SecurityEventToken;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.ejb.Startup;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jose4j.jwt.MalformedClaimException;
import org.jose4j.lang.JoseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

@Startup
@Singleton
@Priority(5)
@Named("SignalsEventHandler")
public class SignalsEventHandler implements IEventHandler {
    private final static Logger logger = LoggerFactory.getLogger(SignalsEventHandler.class);

    public static final String MONGO_PROVIDER_FQCN = "com.independentid.scim.backend.mongo.MongoProvider";

    @ConfigProperty(name = "scim.signals.enable", defaultValue = "false")
    boolean enabled;

    @ConfigProperty(name = "scim.event.enable", defaultValue = "true")
    boolean eventsEnabled;

    @ConfigProperty(name = "scim.signals.pub.enable", defaultValue = "true")
    boolean pubEnabled;

    @ConfigProperty(name = "scim.signals.rcv.enable", defaultValue = "true")
    boolean rcvEnabled;

    @ConfigProperty(name = "scim.signals.pub.types", defaultValue = "*")
    Optional<List<String>> pubTypes;

    @ConfigProperty(name = "scim.signals.rcv.types", defaultValue = "*")
    Optional<List<String>> rcvTypes;

    @ConfigProperty(name = "scim.signals.risc.enable", defaultValue = "false")
    boolean riscEnabled;

    @ConfigProperty(name = "scim.signals.risc.types", defaultValue = "*")
    Optional<List<String>> riscTypes;

    @ConfigProperty(name = "scim.signals.risc.identifier.attrs", defaultValue = "userName,emails")
    Optional<List<String>> riscIdentifierAttrs;

    @ConfigProperty(name = "scim.signals.risc.identifier.addRemoveIsChange", defaultValue = "true")
    boolean riscIdentifierAddRemoveIsChange;

    @ConfigProperty(name = "scim.signals.risc.subject.format", defaultValue = "scim")
    String riscSubjectFormat;

    @ConfigProperty(name = "scim.signals.test", defaultValue = "false")
    boolean isTest;

    @ConfigProperty(name = "scim.prov.providerClass", defaultValue = "com.independentid.scim.backend.memory.MemoryProvider")
    String providerClassName;

    @ConfigProperty(name = "scim.prov.mongo.uri", defaultValue = "mongodb://localhost:27017")
    String mongoUri;

    @ConfigProperty(name = "scim.prov.mongo.dbname", defaultValue = "SCIM")
    String mongoDbName;

    @ConfigProperty(name = "scim.prov.memory.dir", defaultValue = "./scimdata")
    String memoryDir;

    @ConfigProperty(name = "scim.signals.pub.pem.watch", defaultValue = "true")
    boolean pemWatchEnabled;

    SignalsEventReceiver receiverThread;

    protected static final List<Operation> acceptedOps = new CopyOnWriteArrayList<>();

    protected static final FifoCache<Operation> sendErrorOps = new FifoCache<>(1024);

    @Inject
    ConfigMgr configMgr;

    @Inject
    PoolManager pool;

    @Inject
    BackendHandler backendHandler;

    @Inject
    StreamConfigProps configProps;

    SsfHandler ssfClient;

    SignalsEventMapper mapper;

    RiscEventMapper riscMapper;

    StreamMaintenanceScheduler scheduler;

    PendingPushStore pendingPushStore;
    PendingAckStore pendingAckStore;
    MongoClient signalsMongoClient; // only set when scim.prov.providerClass=Mongo
    PushRetryWorker pushRetryWorker;
    PemReloadWatcher pemWatcher;

    boolean ready = false;

    // True while the receive stream's configured issuer key has not been loaded. Nothing is polled until it is.
    volatile boolean pollKeyPending = false;

    public SignalsEventHandler() {
        logger.info("Signals Event Handler constructor called.");
    }

    @Override
    @PostConstruct
    public void init() {
        if (!this.enabled) {
            logger.info("Signals Event Handler *disabled*");
            return;
        }

        try {
            this.ssfClient = SsfHandler.Open(configProps);
        } catch (IOException e) {
            logger.error("Problem opening event steam client: " + e.getMessage(), e);
            throw new RuntimeException(e);
        }
        logStreamsWithoutKey();
        checkConfiguredPollKey();

        List<String> rcvCfgTypes;
        if (rcvTypes.isPresent()) {
            rcvCfgTypes = rcvTypes.get();
        } else {
            rcvCfgTypes = new ArrayList<>();
            rcvCfgTypes.add("*");
        }

        List<String> pubCfgTypes;
        if (pubTypes.isPresent()) {
            pubCfgTypes = pubTypes.get();
        } else {
            pubCfgTypes = new ArrayList<>();
            pubCfgTypes.add("*");
        }

        this.mapper = new SignalsEventMapper(pubCfgTypes, rcvCfgTypes, InjectionManager.getInstance().getGenerator());

        List<String> riscCfgTypes = riscTypes.orElseGet(() -> {
            List<String> all = new ArrayList<>();
            all.add("*");
            return all;
        });
        List<String> riscIdAttrs = riscIdentifierAttrs.orElse(RiscConfig.DEFAULT_IDENTIFIER_ATTRS);
        this.riscMapper = new RiscEventMapper(
                new RiscConfig(riscEnabled, riscCfgTypes, riscIdAttrs,
                        riscIdentifierAddRemoveIsChange, riscSubjectFormat),
                InjectionManager.getInstance().getGenerator());

        try {
            if (isTest)
                Thread.sleep(100);
            else
                Thread.sleep(5000);
        } catch (InterruptedException ignore) {
        }
        SchemaManager mgr = configMgr.getSchemaManager();
        if (mgr == null) {
            logger.error("Signals event handler detected NULL schemamanager");
        }

        logger.info("Signals Event Handler STARTING....");

        Operation.initialize(configMgr);

        this.pendingPushStore = createPendingPushStore();
        this.pendingAckStore = createPendingAckStore();

        this.scheduler = new StreamMaintenanceScheduler();
        installStatusInterrogation();
        wireAckStoreToPollStream();
        installPemWatcher();
        installJwksKeyRefresh();

        startPushRetryWorker();

        if (rcvEnabled) {
            logger.debug("Starting SET Polling Receiver...");
            this.receiverThread = new SignalsEventReceiver(configMgr, this, ssfClient);
        }
        ready = true;
    }

    /**
     * Stream keys are optional. A stream that has none configured is reported once at start-up.
     */
    private void logStreamsWithoutKey() {
        PollStream poll = ssfClient.getPollStream();
        if (poll != null && poll.enabled
                && "NONE".equals(configProps.rcvIssJwksUrl) && "NONE".equals(configProps.rcvIssJwksJson)) {
            logger.warn("Signals poll stream (id={}, endpoint={}) has no issuer key configured: received events are not verified",
                    streamLabel(poll.streamId), poll.endpointUrl);
        }
        PushStream push = ssfClient.getPushStream();
        if (push != null && push.enabled
                && "NONE".equals(configProps.pubPemPath) && "NONE".equals(configProps.pubPemValue)) {
            logger.warn("Signals push stream (id={}, endpoint={}) has no signing key configured: published events are unsigned",
                    streamLabel(push.streamId), push.endpointUrl);
        }
    }

    /**
     * An issuer key value given in configuration does not change while the server runs, so there is nothing to retry: when
     * it cannot be used the poll stream is not started.
     */
    private void checkConfiguredPollKey() {
        PollStream poll = ssfClient.getPollStream();
        if (poll == null || !poll.enabled || poll.issuerKey != null
                || !"NONE".equals(configProps.rcvIssJwksUrl) || "NONE".equals(configProps.rcvIssJwksJson))
            return;
        logger.error("Signals poll stream (id={}, endpoint={}) not started, configuration error: no key for issuer {} could be read from scim.signals.rcv.iss.jwksJson",
                streamLabel(poll.streamId), poll.endpointUrl, configProps.rcvIss);
        poll.state.transitionTo(StreamStatus.DISABLED, "issuer key value could not be read");
    }

    private PendingPushStore createPendingPushStore() {
        if (MONGO_PROVIDER_FQCN.equals(providerClassName)) {
            logger.info("Creating MongoPendingPushStore (uri={}, db={})", ConfigMgr.redactMongoCredentials(mongoUri), mongoDbName);
            this.signalsMongoClient = MongoClients.create(mongoUri);
            MongoPendingPushStore store = new MongoPendingPushStore(signalsMongoClient, mongoDbName);
            store.init();
            return store;
        }
        // Memory provider — pending-push queue is durable on disk under <scim.prov.memory.dir>/events/.
        // NOTE: SCIM resource state under the same memory.dir is NOT durable across crash/restart
        // for the in-memory provider; only the signals queue survives. See docs/Configuration.md.
        Path eventsRoot = Paths.get(memoryDir);
        logger.info("Creating FilePendingPushStore (memory provider) under {}/events", eventsRoot.toAbsolutePath());
        FilePendingPushStore store = new FilePendingPushStore(eventsRoot);
        store.init();
        return store;
    }

    /**
     * PRD-B slice #78: poll-side ack durability. Mirrors
     * {@link #createPendingPushStore} — Mongo when the SCIM backend is Mongo,
     * filesystem under {@code <scim.prov.memory.dir>/events/acks/} otherwise.
     * Reuses the same {@link MongoClient} as the push store when Mongo.
     */
    private PendingAckStore createPendingAckStore() {
        if (MONGO_PROVIDER_FQCN.equals(providerClassName)) {
            // signalsMongoClient was set by createPendingPushStore() above.
            if (this.signalsMongoClient == null) {
                this.signalsMongoClient = MongoClients.create(mongoUri);
            }
            MongoPendingAckStore store = new MongoPendingAckStore(signalsMongoClient, mongoDbName);
            store.init();
            return store;
        }
        Path eventsRoot = Paths.get(memoryDir);
        logger.info("Creating FilePendingAckStore (memory provider) under {}/events/acks", eventsRoot.toAbsolutePath());
        FilePendingAckStore store = new FilePendingAckStore(eventsRoot);
        store.init();
        return store;
    }

    /**
     * Schedules a periodic JWKS reload for any public key that
     * {@link SsfHandler#Open} could not resolve at boot ({@code
     * pollStream.issuerKey} when {@code rcvIssJwksUrl} is set, and
     * {@code pushStream.receiverKey} when {@code pubAudJwksUrl} is set).
     * The task self-cancels once every expected key is loaded so a remote
     * SSF JWKS endpoint that comes online late no longer needs a SCIM restart.
     * Cadence is {@code scim.signals.jwks.refresh.interval} (default 60s).
     * Nothing is polled while the poll issuer key is missing; after
     * {@code scim.signals.rcv.retry.max} failed fetches the poll stream is disabled.
     */
    private void installJwksKeyRefresh() {
        if (ssfClient == null) return;
        PollStream poll = ssfClient.getPollStream();
        PushStream push = ssfClient.getPushStream();

        boolean wantsPollKey = poll != null && poll.enabled
                && !"NONE".equals(configProps.rcvIssJwksUrl)
                && poll.issuerKey == null;
        boolean wantsPushKey = push != null && push.enabled
                && !"NONE".equals(configProps.pubAudJwksUrl)
                && push.receiverKey == null;

        pollKeyPending = wantsPollKey;
        if (!wantsPollKey && !wantsPushKey) return;

        String key = "jwks-refresh";
        long intervalMs = Math.max(1000L, configProps.jwksRefreshInterval);
        logger.warn("JWKS key(s) missing at boot (poll-issuer={}, push-receiver={}); scheduling refresh every {}ms",
                wantsPollKey, wantsPushKey, intervalMs);

        // The fetch made at boot is the first one.
        AtomicInteger failedFetches = new AtomicInteger(1);
        scheduler.scheduleJwksRefresh(key, () -> {
            boolean stillMissing = false;
            if (pollKeyPending && poll.state.getStatus() != StreamStatus.DISABLED) {
                java.security.PublicKey reloaded = null;
                try {
                    reloaded = configProps.getIssuerPublicKey();
                } catch (RuntimeException e) {
                    logger.warn("Could not read poll issuer key: {}", e.toString());
                }
                if (reloaded != null) {
                    poll.issuerKey = reloaded;
                    pollKeyPending = false;
                    logger.info("JWKS refresh loaded poll issuer key (kid={})", configProps.rcvIss);
                } else if (failedFetches.incrementAndGet() >= configProps.rcvRetryMax) {
                    logger.error("Signals poll stream (id={}, endpoint={}) disabled: issuer key not loaded after {} attempts",
                            streamLabel(poll.streamId), poll.endpointUrl, failedFetches.get());
                    poll.state.transitionTo(StreamStatus.DISABLED, "issuer key could not be loaded");
                } else {
                    stillMissing = true;
                }
            }
            if (push != null && push.enabled
                    && !"NONE".equals(configProps.pubAudJwksUrl)
                    && push.receiverKey == null) {
                java.security.PublicKey reloaded = configProps.getAudPublicKey();
                if (reloaded != null) {
                    push.receiverKey = reloaded;
                    logger.info("JWKS refresh loaded push receiver key (kid={})", configProps.pubAud);
                } else {
                    stillMissing = true;
                }
            }
            if (!stillMissing) {
                logger.info("JWKS refresh: {}; cancelling refresh task",
                        pollKeyPending ? "poll issuer key not loaded" : "all expected keys loaded");
                scheduler.cancelJwksRefresh(key);
            }
        }, Duration.ofMillis(intervalMs));
    }

    private void installPemWatcher() {
        if (!pubEnabled || ssfClient == null) return;
        PushStream push = ssfClient.getPushStream();
        if (push == null) return;
        this.pemWatcher = PemReloadWatcher.maybeInstall(
                configProps.pubPemPath,
                configProps.pubPemValue,
                pemWatchEnabled,
                push,
                configProps::getIssuerPrivateKey);
    }

    private void wireAckStoreToPollStream() {
        if (ssfClient == null) return;
        PollStream poll = ssfClient.getPollStream();
        if (poll == null) return;
        poll.ackStore = this.pendingAckStore;
    }

    private void startPushRetryWorker() {
        if (!pubEnabled || ssfClient == null) return;
        PushStream pushStream = ssfClient.getPushStream();
        if (pushStream == null || !pushStream.enabled) return;
        this.pushRetryWorker = new PushRetryWorker(pushStream, pendingPushStore);
        this.pushRetryWorker.start();
    }

    private void installStatusInterrogation() {
        PushStream push = ssfClient.getPushStream();
        if (push != null && push.enabled) {
            if (push.client == null) push.setSslContext(null);
            push.statusResolver = new StatusEndpointResolver(push.client);
            push.issuerKeyReloader = configProps::getIssuerPrivateKey;
            String key = "push:" + streamLabel(push.streamId);
            Runnable idleVerifyRun = () -> runIdleVerify(push);
            push.state.addTransitionListener((oldS, newS) -> {
                if (newS == StreamStatus.PAUSED) {
                    scheduler.schedulePausedRecheck(key, push::pausedRecheck,
                            Duration.ofMillis(push.statusCheckInterval));
                    scheduler.cancelIdleVerify(key);
                } else if (oldS == StreamStatus.PAUSED) {
                    scheduler.cancelPausedRecheck(key);
                    if (newS == StreamStatus.ENABLED) {
                        scheduler.scheduleIdleVerify(key, idleVerifyRun,
                                Duration.ofMillis(push.idleVerifyInterval));
                    }
                } else if (newS == StreamStatus.DISABLED) {
                    scheduler.cancelIdleVerify(key);
                }
            });
            if (push.state.getStatus() == StreamStatus.ENABLED) {
                scheduler.scheduleIdleVerify(key, idleVerifyRun,
                        Duration.ofMillis(push.idleVerifyInterval));
            }
        }
        PollStream poll = ssfClient.getPollStream();
        if (poll != null && poll.enabled) {
            if (poll.client == null) poll.setSslContext(null);
            poll.statusResolver = new StatusEndpointResolver(poll.client);
            String key = "poll:" + streamLabel(poll.streamId);
            poll.state.addTransitionListener((oldS, newS) -> {
                if (newS == StreamStatus.PAUSED) {
                    scheduler.schedulePausedRecheck(key, poll::pausedRecheck,
                            Duration.ofMillis(poll.statusCheckInterval));
                } else if (oldS == StreamStatus.PAUSED) {
                    scheduler.cancelPausedRecheck(key);
                }
            });
        }
    }

    private void runIdleVerify(PushStream push) {
        if (push.state.getStatus() != StreamStatus.ENABLED) return;
        Instant last = push.getLastSuccessfulPush();
        if (last == null) return;
        long idleMs = Duration.between(last, Instant.now()).toMillis();
        if (idleMs < push.idleVerifyInterval) return;
        SecurityEventToken verify = VerifyEventBuilder.build(push);
        logger.info("Idle threshold reached on push stream; sending verify event jti={}", verify.getJti());
        push.pushEvent(verify);
    }

    public boolean notEnabled() {
        return !enabled || !eventsEnabled;
    }

    public void consume(Object txn) {
        if (txn == null) {
            logger.warn("Ignoring invalid replication message.");
            return;
        }

        if (txn instanceof SecurityEventToken) {
            SecurityEventToken event = (SecurityEventToken) txn;
            String jti = event.getJti();
            String refusal = checkIssuerAndAudience(event);
            if (refusal != null) {
                logger.warn("Received SET jti={} not applied: {}", jti, refusal);
                recordAck(this.pendingAckStore, ssfClient.getPollStream(), jti);
                return;
            }
            Operation op = mapper.MapSetToOperation(event, configMgr.getSchemaManager());
            if (logger.isDebugEnabled())
                logger.debug("\tReceived SCIM Event:\n" + event.toPrettyString());
            if (op == null) {
                logger.info("Received non-provisioning SET jti={} — acking only", jti);
                recordAck(this.pendingAckStore, ssfClient.getPollStream(), jti);
                return;
            }
            try {
                String tranId = event.getTxn();
                if (tranId != null) {
                    ScimResource txnResource = backendHandler.getTransactionRecord(tranId);
                    if (txnResource != null) {
                        recordAck(this.pendingAckStore, ssfClient.getPollStream(), jti);
                        logger.warn("Duplicate transaction detected jti={} txn={} — acking, not re-applying",
                                jti, tranId);
                        return;
                    }
                }
            } catch (BackendException e) {
                logger.error("Backend error fetching transaction (jti={}): {}", jti, e.getMessage());
                return;
            } catch (MalformedClaimException e) {
                recordAck(this.pendingAckStore, ssfClient.getPollStream(), jti);
                logger.error("Invalid txn value jti={} — acking and ignoring event", jti);
                return;
            }
            logger.info("Applying received SET jti={} op={}", jti, op.getClass().getSimpleName());
            acceptedOps.add(op);
            pool.addJobAndWait(op);
            recordAck(this.pendingAckStore, ssfClient.getPollStream(), jti);
        }
    }

    /**
     * Compares a received event with the issuer and audience configured for the receive stream. A setting left at its default is
     * not compared.
     *
     * @return null when the event is acceptable, otherwise the reason it is not.
     */
    private String checkIssuerAndAudience(SecurityEventToken event) {
        if (isConfigured(configProps.rcvIss)) {
            JsonNode iss = event.toJsonNode().get("iss");
            if (iss == null || !configProps.rcvIss.equals(iss.asText()))
                return "issuer does not match scim.signals.rcv.iss";
        }
        if (isConfigured(configProps.rcvAud) && !hasConfiguredAudience(event.toJsonNode().get("aud")))
            return "audience does not match scim.signals.rcv.aud";
        return null;
    }

    /** An event may name one audience or several, and so may the setting (comma separated). One in common is enough. */
    private boolean hasConfiguredAudience(JsonNode aud) {
        if (aud == null) return false;
        for (String wanted : configProps.rcvAud.split(",")) {
            if (aud.isTextual() && wanted.trim().equals(aud.asText())) return true;
            for (JsonNode item : aud) {
                if (wanted.trim().equals(item.asText())) return true;
            }
        }
        return false;
    }

    /** The name a stream is known by in logs and task keys: its id, or "default" when it has none. */
    private static String streamLabel(String streamId) {
        return streamId == null ? "default" : streamId;
    }

    private static boolean isConfigured(String value) {
        return value != null && !value.isBlank() && !"DEFAULT".equals(value);
    }

    public FifoCache<Operation> getSendErrorOps() { return sendErrorOps; }

    public int getSendErrorCnt() { return sendErrorOps.size(); }

    /**
     * Lightweight push-stream metrics for health/devops surfaces. Returns
     * {@code null} when signals are disabled or the push stream is not
     * configured — callers should null-check rather than render zero values
     * for a non-existent stream.
     */
    public PushMetrics getPushMetrics() {
        if (!enabled || ssfClient == null) return null;
        PushStream push = ssfClient.getPushStream();
        if (push == null) return null;
        return new PushMetrics(
                push.streamId,
                push.state.getStatus(),
                push.state.getErrorMsg(),
                push.getPushSuccessCount(),
                push.getPushFailureCount(),
                push.getLastPushFailureMessage(),
                push.getLastPushFailureAt(),
                push.getLastSuccessfulPush()
        );
    }

    public record PushMetrics(
            String streamId,
            StreamStatus status,
            String stateErrorMsg,
            long successCount,
            long failureCount,
            String lastFailureMessage,
            Instant lastFailureAt,
            Instant lastSuccessAt
    ) {}

    /**
     * PRD-B slice #73: single inline {@link PushStream#attemptOnce} per SET; on
     * any non-Success outcome the SET is enqueued to {@link PendingPushStore}
     * and the worker drives retry. The producer thread MUST NOT block on push
     * health, throw, or drop events — those invariants are the whole point of
     * the durability slice.
     */
    @Override
    public void publish(Operation op) {
        if (!pubEnabled || ssfClient == null) return;
        RequestCtx ctx = op.getRequestCtx();
        if (ctx != null && ctx.isReplicaOp()) return;
        PushStream push = ssfClient.getPushStream();
        if (push == null) return;

        List<SecurityEventToken> events = new ArrayList<>();
        List<SecurityEventToken> scimEvents = mapper.MapOperationToSet(op);
        if (scimEvents != null) events.addAll(scimEvents);
        // RISC events derived from the same operation ride the same push stream.
        if (riscMapper != null) events.addAll(riscMapper.mapToRiscEvents(op));
        if (events.isEmpty()) return;

        for (SecurityEventToken token : events) {
            attemptInlineAndEnqueueOnFailure(push, pendingPushStore, token, op);
        }
    }

    /**
     * Visible for testing. Performs one {@link PushStream#attemptOnce} and, on
     * any non-Success result, signs the SET with the stream's current issuer
     * key (which {@code attemptOnce} may have just reloaded) and enqueues it
     * for the retry worker.
     */
    static void attemptInlineAndEnqueueOnFailure(PushStream push,
                                                 PendingPushStore store,
                                                 SecurityEventToken token,
                                                 Operation originatingOp) {
        String jti = token.getJti();
        AttemptResult result = push.attemptOnce(token);
        if (result instanceof AttemptResult.Success) {
            logger.debug("Inline push of SET succeeded jti={} streamId={}", jti, push.streamId);
            return;
        }

        // Per-event WARN so the operator sees the failure once at the producer seam.
        // PushStream.postOnce already logged the HTTP/transport detail; this line ties
        // the failure to the originating SCIM op and notes the enqueue-for-retry path.
        if (result instanceof AttemptResult.Failure f) {
            logger.warn("Inline push of SET failed jti={} streamId={} classification={} msg={} — enqueueing for retry",
                    jti, push.streamId,
                    f.classification().getClass().getSimpleName(), f.errorMsg());
        } else if (result instanceof AttemptResult.StreamNotEnabled n) {
            logger.warn("Inline push of SET skipped jti={} streamId={} streamStatus={} reason={} — enqueueing for retry",
                    jti, push.streamId, n.status(), n.reason());
        }

        String signed = signForStorage(push, token);
        if (signed == null) {
            sendErrorOps.add(originatingOp);
            return;
        }
        try {
            store.enqueue(PendingPushRecord.ofNew(
                    push.streamId,
                    jti,
                    signed,
                    PendingPushState.pending,
                    Instant.now()
            ));
        } catch (RuntimeException re) {
            logger.error("Failed to enqueue pending push (streamId={}, jti={}): {}",
                    push.streamId, jti, re.getMessage(), re);
            sendErrorOps.add(originatingOp);
        }
    }

    /**
     * PRD-B slice #78: write a poll-side ack into the durable {@link PendingAckStore}
     * under the receiving stream's id. No-op if either the store or the stream's id
     * is unavailable (e.g., pre-registration window) — receivers fall back to
     * delivering acks on the next poll once the store is wired and the stream id is
     * known.
     */
    static void recordAck(PendingAckStore store, PollStream poll, String jti) {
        if (store == null || poll == null || poll.streamId == null) return;
        try {
            store.enqueue(poll.streamId, jti, Instant.now());
        } catch (RuntimeException re) {
            logger.error("Failed to enqueue pending ack (streamId={}, jti={}): {}",
                    poll.streamId, jti, re.getMessage(), re);
        }
    }

    private static String signForStorage(PushStream push, SecurityEventToken token) {
        if (push.aud != null) token.setAud(push.aud);
        token.setIssuer(push.iss);
        try {
            return token.JWS(push.issuerKey);
        } catch (JoseException | MalformedClaimException e) {
            logger.error("Cannot sign SET for storage (streamId={}, jti={}): {}",
                    push.streamId, token.getJti(), e.getMessage());
            return null;
        }
    }

    @Override
    public boolean isProducing() {
        if (ssfClient == null || ssfClient.getPushStream() == null)
            return true;
        return ssfClient.getPushStream().state.getStatus() == StreamStatus.ENABLED;
    }

    @Override
    @PreDestroy
    public void shutdown() {
        if (notEnabled())
            return;
        if (this.receiverThread != null) this.receiverThread.shutdown();
        if (this.pushRetryWorker != null) this.pushRetryWorker.shutdown();
        if (this.pemWatcher != null) this.pemWatcher.close();

        try {
            if (this.ssfClient != null && this.ssfClient.getPushStream() != null)
                this.ssfClient.getPushStream().Close();
        } catch (IOException ignore) {
        }
        if (this.scheduler != null) {
            this.scheduler.shutdown();
        }
        if (this.signalsMongoClient != null) {
            try { this.signalsMongoClient.close(); } catch (RuntimeException ignore) {}
        }
        acceptedOps.clear();
    }
}
