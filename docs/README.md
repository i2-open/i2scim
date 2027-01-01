<img src="i2scim-mascot.png" alt="i2scim.io" height="100">

# What is **i2scim**?

**i2scim** is a Kubernetes (K8S) deployable server implementation of the IETF SCIM 
specification for provisioning of 
Identities as an directory service. **i2scim** is as a generalized SCIM engine that supports configured endpoints 
and schemas defined in json. Unlike other SCIM implementations, **i2scim** does not have fixed resource types.
**i2scim** reads a K8S `configMap` containing JSON formatted definitions of resources and attributes (aka SCIM Schema).
At its core, **i2scim** is a JSON document centric engine that converts from the SCIM Restful HTTP API to backend 
persistence services such as MongoDb.

This open source project licensed under the Apache License 2.0.

**i2scim** is extensible in key ways:
* It can configured to support custom attributes/claims, and object types for special purposes
* For deployers looking to implement SCIM as a standard User provisioning API for their application, **i2scim** may be
adapted to act as a gateway to internal proprietary identity APIs by implementing a custom provider.
* It has a built in events interface that can be used to trigger async events and notifications (more to come).

- For more information on System for Cross-domain Identify Management(SCIM), See "What is SCIM?" below.

## Recent Updates

The published image is `independentid/i2scim-universal:0.11.0` (also tagged `latest`),
built for `linux/amd64` and `linux/arm64`.

### Release 0.11.0

A hardening release. It tightens how access rules, credentials and events are handled, and
makes Bulk requests available when security is enabled. No configuration property is renamed or
removed, but responses change in several places. Review the list below before upgrading.

Behavior changes in 0.11.0:

Access rules

* **Create.** Only the attributes the matching `add` rule lists in `targetAttrs` are stored, on
  both backends. This includes `password`: list it if clients set one at creation.
* **Replace (PUT).** Attributes the actor may not modify keep their stored values and the request
  succeeds. Events report only what was changed.
* **PATCH.** An operation without a `path` applies the attributes the actor may modify and ignores
  the others. An operation whose `path` leads to an attribute the actor may not modify refuses the
  whole request with 403. An actor allowed to modify a complex attribute may now patch its
  sub-attributes by path.
* **Read-only attributes.** Values sent by a client for read-only attributes (for example `id`,
  `meta` and `groups`) are ignored on create and on a PATCH without a `path`. A PATCH `path` that
  names one returns 400 with `scimType` `mutability`.
  `groups` always reflects membership of the Group resources on the server, on both backends. A
  `groups` value supplied when a user is created is no longer kept.
* **Sorting.** A request with a `sortBy` attribute the actor has no `search` right on is refused,
  with or without a filter. An attribute the actor may search but not read, such as `password`,
  may be sorted on.
* **Status codes.** A request refused by an access rule returns 403 when the client is
  authenticated and 401 when it is anonymous.
* **Listing.** On the memory backend, an actor limited to certain attributes can list resources
  without a server error.

Bulk

* **Bulk with security enabled.** Each operation is authorized as if it were sent on its own, and a
  refused operation has its own 403 in the response. An anonymous request with no allowed operation
  is refused as a whole with 401.
* **Order.** An operation that refers to a `bulkId` runs after the operation that defines it, even
  when the client sent it first. A request with no forward reference runs exactly as sent. The
  response lists the entries in the order the client sent them.
* **Checked first.** All operations are checked before the first one runs. An operation fails the
  check when it is malformed (400), refused by an access rule (403), refers to a `bulkId` that no
  operation defines or that belongs to a `PUT`, `PATCH` or `DELETE` (400), is part of a reference loop or depends on one (409; loops are not
  resolved), or depends on an operation that failed the check (400).
* **Error limit.** If the request has `failOnErrors` and the operations that failed the check reach
  it, nothing runs and only those operations are listed. Otherwise the good operations run.
  Failures at run time, such as a uniqueness conflict, also count toward `failOnErrors`, and so
  does an operation whose reference points at one (400). Operations that were not run do not appear
  in the response. Without `failOnErrors` every operation is processed and reported.
* **Server cap.** `scim.bulk.max.errors` now defaults to 0, which is off (it was 5). When set, it
  stops a request part-way after that many operations have failed at run time. Operations that
  failed the check do not count toward it, so it never leaves a request with nothing run. It
  applies beside `failOnErrors`; whichever is reached first stops the request.
* **References.** `bulkId` references are resolved in attribute values and in paths, for example
  `PATCH /Groups/bulkId:g1` to change a group created in the same request (also `PUT` and
  `DELETE`). References in paths are an i2scim extension and other SCIM servers may reject them.
  Two operations that define the same `bulkId` refuse the whole request with 409.
* **Rules that depend on a reference.** An access rule whose target filter reads an attribute
  holding a reference, and any operation with a reference in its path, is checked again once the
  resource exists. A refusal at that point is a 403 for that operation, and the operations already
  run stay applied.

Authentication

* **Bearer tokens.** `scim.security.authen.jwt=false` now turns bearer tokens off. A token needs a
  `scope` claim that is a space-separated string. Malformed credentials return 401.
* **Example manifests.** The example Kubernetes manifests no longer contain a usable token key. Set
  `mp.jwt.verify.publickey` to the key of your own issuer. If a deployment was made from an earlier
  example, replace its key.

Open Policy Agent (OPA)

* **Input.** The policy input no longer includes the `Authorization` header or `auth.token`. Policies
  that parsed the token need to use the other `auth` values.
* **Answers.** A request the policy does not allow returns 403, or 401 when anonymous. If the policy
  can't be reached, or answers with an error or an empty result, the request returns 500.
* **Bulk.** The policy is called once for each operation. See
  [OPA Access Control](OPA_AccessControl.md).

Events

* **PATCH events.** Attributes that are never returned, such as `password`, are not included, and a
  PATCH that changes only those publishes no event. Receivers that relied on PATCH events to copy
  passwords no longer get them. A PATCH without a `path` now publishes an event.
* **Received events.** When `scim.signals.rcv.iss` or `scim.signals.rcv.aud` is set, an event with
  another value is logged, acknowledged and not applied.
* **Receiver keys.** When `scim.signals.rcv.iss.jwksUrl` is set, polling waits until the key is
  loaded. The load is retried every `scim.signals.jwks.refresh.interval`; after
  `scim.signals.rcv.retry.max` failures the receive stream is disabled until restart. A key in
  `scim.signals.rcv.iss.jwksJson` that can't be used is reported as a configuration error and the
  receive stream does not start.
* **Unsigned streams.** Streams without a key keep working. The server logs one warning for each at
  start.

Backends and logs

* **Memory backend.** An `id` is found only under its own resource type; elsewhere it returns 404.
  A conditional delete that does not match returns 404 and removes nothing.
* **Mongo backend.** A list request stops reading once it passes `scim.query.max.resultsize`. The
  `totalResults` reported with that error is the limit plus one.
* **Files and logs.** The server no longer writes a `test.prop` file, and Mongo addresses in logs do
  not show the login. Delete any `test.prop` left under `scim.root.dir` by an earlier release.

### Release 0.10.9

A security release. No configuration or API changes; upgrading from 0.10.8 is a drop-in image swap.
All deployments should upgrade.

* **Security:** corrected password validation for internal users (users stored in SCIM). After
  the credentials are received, the server validates the password against the user's record
  with a SCIM filter comparison (`password eq <value>`). That comparison was built by passing
  the value to the filter parser without quotes. It is now built directly, so the whole
  password is always one value. Processing of the HTTP Basic `Authorization` header itself is
  unchanged, as is the filter parser used for SCIM search requests.
* **Security:** the image is rebuilt on a refreshed Chainguard JRE base, which clears the 3 High
  and 1 Low vulnerabilities reported against the 0.10.8 image. All were in the base OS glibc
  packages (CVE-2026-136270, CVE-2026-146837, CVE-2026-146838 and CVE-2026-145112). The image
  runs on OpenJDK 27.0.1.1.
* **Platform:** upgraded to Quarkus 3.40.2.1, a maintenance update of 3.40.2.

Behavior changes in 0.10.9:

* **Roles at Basic login.** An internal user whose SCIM record has a `roles` value can now
  authenticate with HTTP Basic, and the `value` of each role is applied to the session as
  described in [Access Control](AccessControl.md). In earlier releases such a login failed with
  a server error, so stored roles never took effect over Basic. Before upgrading, review which
  users hold `roles` values and which ACIs name those roles.
* **Less output on the authentication path.** The server no longer echoes request details to
  standard output while authenticating. Review the retention of container logs captured from
  earlier releases.

### Release 0.10.8

A security release. No configuration or API changes; upgrading from 0.10.7 is a drop-in image swap.

* **Security:** the image is rebuilt on a refreshed Chainguard JRE base, which clears all 9 High
  and 6 Medium vulnerabilities reported against the 0.10.7 image. Every one was in the base OS
  packages (OpenSSL and expat), for example CVE-2026-107493 and CVE-2026-124709 (OpenSSL). The
  image runs on OpenJDK 27.0.1.1.
* **Platform:** upgraded to Quarkus 3.40.2, a maintenance update of 3.40.1.2.

### Release 0.10.7

A security release. No configuration or API changes; upgrading from 0.10.6 is a drop-in image swap.

* **Security:** the image is rebuilt on a refreshed Chainguard JRE base, which clears all 12
  Critical and 41 High vulnerabilities reported against the 0.10.6 image. Every one was in the
  base OS and Java runtime packages (OpenJDK, glibc, CA certificates, brotli), for example
  CVE-2026-111497 (brotli) and CVE-2026-114938 (OpenJDK). The image runs on OpenJDK 27.0.1.1.
* **Platform:** upgraded to Quarkus 3.40.1.2, a maintenance update of 3.40.1.

### Release 0.10.6

A security and hardening release. There is no `0.10.5`: that tag was already taken on Docker Hub.

* **Security:** upgraded to Quarkus 3.40.1, which fixes two jackson-databind denial-of-service
  vulnerabilities (CVE-2026-91776, CVE-2026-91777) present in 0.10.4 and earlier. The bundled
  jackson-databind moves from 2.22.2 to the patched 2.21.7; the lower version number is expected.
  The image's Chainguard JRE base is pinned by digest
  ([#112](https://github.com/i2-open/i2scim/issues/112)).
* **Check your clients before upgrading:**
  * Creating or updating a resource that breaks a uniqueness rule returns `409 Conflict`, not
    `400` ([#111](https://github.com/i2-open/i2scim/issues/111)).
  * `count=0` on a search returns only the total, with no resources. It used to mean "no limit"
    ([#108](https://github.com/i2-open/i2scim/issues/108)).
* **In-memory backend only:** timestamps are now always written in UTC. If the server ran on a
  JVM not set to UTC, `meta` dates stored by earlier versions will read back shifted by that
  offset ([#110](https://github.com/i2-open/i2scim/issues/110)).
* **With security enabled, bulk requests did not work in this release:** each operation in a bulk
  request was refused with `403`. Release 0.11.0 authorizes each operation on its own
  ([#117](https://github.com/i2-open/i2scim/issues/117)).
* **Fewer server errors:** bad requests (malformed JSON, filters or paging values, invalid PATCH
  paths, bad base64) now get a SCIM `400` error instead of a `500`, and a bad operation in a
  bulk request no longer fails the whole request
  ([#107](https://github.com/i2-open/i2scim/issues/107)–[#111](https://github.com/i2-open/i2scim/issues/111)).
* **PATCH fixes:** adding an array of values (for example Group `members`) no longer fails, and
  PATCH on multi-valued attributes follows RFC 7644, fixing a case where values could be lost
  ([#105](https://github.com/i2-open/i2scim/issues/105),
  [#109](https://github.com/i2-open/i2scim/issues/109)).
* **Images are published only to Docker Hub** (`independentid/i2scim-universal`). Ignore any
  `ghcr.io/i2-open/i2scim` image you may have pulled.
* Library users of `i2scim-core` and `i2scim-client`: `Meta.ScimDateFormat` was removed (use
  `Meta.formatDate` / `Meta.parseDate`), and the client now reports `400 invalidPath` as
  `InvalidPathException`.

### Release 0.10.4

A maintenance release: a platform upgrade and a schema fix. The `0.10.2` and `0.10.3` images on
Docker Hub were interim builds, so deploy `0.10.4`. It also includes everything in 0.10.2 below.

* **Schema fix: `externalId`** ([#99](https://github.com/i2-open/i2scim/issues/99))
  * The common schema now spells the attribute `externalId` (RFC 7643). It was previously
    `externalid`.
  * On the MongoDB backend, filters match `externalId` and other core attributes (`schemas`,
    `meta.*`) regardless of case.
  * Existing data and older saved schemas keep working, with no migration needed.
* **Platform upgrade** ([#100](https://github.com/i2-open/i2scim/issues/100))
  * Upgraded to Quarkus 3.39.5, with dependencies refreshed and aligned to the Quarkus BOM.
  * Fixed a MongoDB backend startup failure under the new Quarkus version.
  * The Docker Compose files use `mongo:8.2`, because `mongo:8.0` fails on recent Linux kernels.
  * Building from source requires Maven 3.9.6 or later. Use the included `./mvnw`.
* The image's version label now matches its tag.

### Release 0.10.2

* **New: RISC account events (opt-in)** — i2scim can emit
  OpenID RISC security events alongside
  its SCIM events:
  * *Account Purged* when a User is deleted.
  * *Account Enabled / Disabled* when `active` changes.
  * *Identifier Changed* when `userName` or `emails` change.
  * Enable with `scim.signals.risc.enable=true`. Tune with `scim.signals.risc.types`,
    `scim.signals.risc.identifier.attrs` and `scim.signals.risc.subject.format`
    (`scim`, `email`, `username` or `phone`). See [Configuration](Configuration.md).
* **Observability**
  * **Action required:** Prometheus metrics moved from `/metrics` to `/q/metrics`, and the
    endpoint is now anonymous. Update your scrape config or `prometheus.io/path` annotation.
    The bundled K8s manifests are already updated.
  * Optional JSON console logging (`QUARKUS_LOG_CONSOLE_JSON=true`). Set `NODE_ID` and
    `CLUSTER_NAME` to label each instance. Default output is unchanged (text).
  * The server logs its version at startup and reports it when registering with an SSF server.
* **Easier event-delivery troubleshooting**
  * Failed pushes are logged as warnings, and stream state changes are logged.
  * Per-stream success and failure counts appear on the readiness health endpoint.

### Release 0.10.1

Makes event streams (Shared Signals) more reliable and easier to operate, matching the behaviour
of [goSignals](https://github.com/i2-open/i2goSignals/blob/master/docs/operations.md).

* **Clear stream states**
  * Streams report `enabled`, `paused` (recovers on its own) or `disabled` (needs an operator).
  * Existing `ssfConfig.json` files upgrade automatically.
* **Smarter retries**
  * Retry behaviour depends on the HTTP response. For example, `403` stops, and `429` honours
    `Retry-After`.
  * i2scim checks the receiver's `/status` endpoint to tell an outage from a deliberate pause.
  * Keepalives on idle streams detect broken paths early.
* **No lost events**
  * Pending events and acknowledgements survive restarts. They are kept in MongoDB or on disk,
    depending on the backend.
  * A slow receiver no longer slows the SCIM API.
  * Retries are bounded by time (default 6 hours).
* **Operations**
  * Key file changes are picked up automatically.
  * Disk and queue usage raise warnings at configurable thresholds.
  * New settings are under `scim.signals.pub.*` and `scim.signals.rcv.*`.
* **Security and fixes**
  * Patched CVE-2026-39852 and CVE-2026-41417.
  * An unreachable JWKS endpoint no longer blocks startup.

### Release 0.10.0

* **One image for all backends** — `independentid/i2scim-universal` replaces `i2scim-mem` and
  `i2scim-mongo`. Choose the backend at runtime with `scim.prov.providerClass`.
* **Supply-chain hardening** — Images include OCI labels, an embedded SBOM and build provenance,
  and are multi-arch (amd64/arm64).
* The build is simplified to three Maven modules. Maven Central publishing is dormant (see
  [publishing.md](publishing.md) and [DECISIONS.md](../DECISIONS.md)).

### Release 0.9.1

* Security update: patched CVE-2025-27820 (Apache HttpClient).

### Release 0.9.0

* SPIFFE-compatible TLS for SSF connections.
* Trust certificates can be loaded from a file or an environment variable
  (`scim.signals.ssf.trust.certs.path` / `scim.signals.ssf.trust.certs.value`).
* Upgraded to Java 25 and Quarkus 3.34.3 (RESTEasy Reactive).
* Fixed an intermittent error when polling for events.

### Release 0.8.1

* Custom CA trust roots for SSF servers (for example, self-signed or SPIFFE cluster certificates).
* Upgraded to Quarkus 3.30.8.

### Release 0.8.0

* Supports the latest [SCIM Events draft](https://www.ietf.org/archive/id/draft-ietf-scim-events-16.html),
  with updated event URIs and asynchronous event processing.
* More robust push/poll connections to SSF servers (for example, i2goSignals).
* Upgraded to Java 21 on a hardened Eclipse Temurin image.

### Release 0.7.0

* **New: security events** — Support for the
  [SCIM Events](https://datatracker.ietf.org/doc/draft-ietf-scim-events/) draft and
  [OpenID Shared Signals Framework (SSF) draft 02](https://openid.net/specs/openid-sharedsignals-framework-1_0-02.html).
  See the [Signals documentation](Signals.md).
* A single distribution where the backend store is chosen by environment settings.
* Improved Docker Compose support. Upgraded to Quarkus 3.1.1.

### Release 0.6.1

* Documentation and CVE fixes.
* All i2scim modules are available in Maven.

### Release 0.6.0-Alpha

* **New:** externalised access policy using Open Policy Agent. See
  [i2scim Access Control With OPA](OPA_AccessControl.md).

### Release 0.5.0-Alpha

First public preview. Deployable on K8S with a MongoDB or in-memory backend.

* Core SCIM protocol (RFC 7644), except Bulk requests.
* Configurable resource types and schema (RFC 7643).
* HTTP conditional requests (RFC 7232).
* LDAP-style access control (see [AccessControl.md](AccessControl.md)).
* Basic and JWT authentication.

## What is i2scim useful for?
**i2scim** is a K8S deployable service that supports scenarios such as:
* An extensible identity data store for customer/user accounts shared by one or more services in a K8S cluster.
* An account provisioning service for integration with enterprise provisioning connectors.
* A standardized, interoperable web gateway for an internal database or API.
* An event engine that can be used to trigger and receive asynchronous events via message queues such as Apache Kafka.
  
## How do I get started?

* Github
    * [GitHub Repository](https://github.com/i2-open/i2scim)
    * [Discussions](https://github.com/i2-open/i2scim/discussions)
    * [Issues](https://github.com/i2-open/i2scim/issues)
    * [Contributing](CONTRIBUTING.md)
    * [Notes for developers](DeveloperNotes.md)
* Quick Starts
    * [Building and running locally](#building-and-running) — see below.
    * [Kubernetes deployment (memory or MongoDB backend)](../i2scim-server/k8s/README.md).
* General Documentation
    * [Configuration](Configuration.md) - i2scim Configuration Properties
    * [i2scim Access Control](AccessControl.md) - Standalone access control using i2scim
    * Open Policy Agent [Integrated Access Control](OPA_AccessControl.md) - Access control using an external [OPA Agent](https://www.openpolicyagent.org).

## Building and Running

i2scim is a three-module Maven project (`i2scim-core`, `i2scim-client`, `i2scim-server`) on Java 25 and Quarkus 3.40.x.

```bash
# Build everything (skips tests by default):
mvn install

# Build + run tests (requires MongoDB on localhost:27017 with admin/t0p-Secret):
mvn install -DskipTests=false

# Run the server in dev mode at http://localhost:8080/ :
mvn -pl i2scim-server quarkus:dev

# Build a multi-arch Docker image and push to docker.io/independentid:
./build.sh -p --tag <ver>
```

Releases are cut from a GitHub release and the Docker Hub image is pushed with `./build.sh -p`; see [Releasing the Docker image](publishing.md#releasing-the-docker-image-active-process) for the checklist (including refreshing the pinned Chainguard base-image digest).

The published Docker image is `independentid/i2scim-universal:<tag>`. The same image runs against the in-memory backend or MongoDB; the choice is made at runtime via `scim.prov.providerClass`. See [Configuration](Configuration.md) for the full property list and [k8s/README.md](../i2scim-server/k8s/README.md) for cluster deployment.

## i2scim Feature Details

* Configurable schema support - i2scim supports resource type schema definitions (as described in RFC7643) loaded 
  through K8S ConfigMap definitions. 
* Full SCIM V2 (RFC7644) protocol support including JSON Patch and Bulk requests.
* Support for HTTP HEAD and HTTP Conditional [RFC7232](https://datatracker.ietf.org/doc/html/rfc7232) qualifiers.
* Kubernetes deployment using docker on Intel and ARM64 (e.g. Raspberry Pi).
* SmallRye DevOps Health, Liveness and performance interceptor support ready (e.g. grafana).
* Event system enables support for enhancements such as Apache Kafka and server-to-server multi-master replication (see
  other).
* Security features
    * [Access Control](AccessControl.md) support - acis are defined in json format (as a configuration file) and are an evolved  
      version of many popular LDAP server ACI formats. i2scim acis are intended ot support the requirements defined in:
      [RFC2820](https://datatracker.ietf.org/doc/rfc2820/).
    * HTTP Authentication Mechanisms
        * [RFC7523](https://tools.ietf.org/html/rfc7523) JWT Bearer tokens - i2scim uses
          the [Quarkus SmallRye JWT](https://quarkus.io/guides/security-jwt) libraries for authentication.
        * [RFC7617](https://tools.ietf.org/html/rfc7617) HTTP Basic - i2scim supports HTTP basic authentication of users
          against Users stored in i2scim.
    * Secure password support using PBKDF2 (Password Basked Key Derivation Function 2) with salt and pepper hash for
      FIPS 140 compliance.
    * Note: at this time, i2scim does not support a web (html) interface and does not have built in support for
      session control (cookies) for browsers. Each HTTP request is individually authenticated and authorized.
* Other features:
    * i2scim may be adapted to act as a gateway (by implelementing the IScimProvider interface) databases and API 
      services.
    * Supports "virtual" attribute extensions enabling custom mapping and handling (e.g. password policy).
    * `IScimPlugin` interface enables pre and post transaction custom actions.
    * `IEventHandler` interface enables deployment of asynchronous event handlers (e.g. for replication or security
      events)
      `IVirtualValue` enables support for derived or calculated values.
    * Built on the [Quarkus](https://quarkus.io) platform version 2.16.3.Final for smaller deployments with faster 
      startup
      running in Docker containers.

Note: Inter-SCIM server replication services are not currently part of this project and are currently only supported as
part of a database cluster. For fault-tolerant scaled systems use i2scim deployed
with a [MongoDB cluster on K8S](../i2scim-server/k8s/README.md) along with an enterprise MongoDB
deployment.

## Where can I get more help if needed?
Open Source i2scim is maintained by Independent Identity Incorporated on a best effort sponsored basis.
For more information, please email [info@independentid.com](mailto:pinfo@independentid.com).
-----
## What is SCIM?

SCIM (System for Cross-domain Identity Management) is an IETF specified protocol and schema designed to support 
simple cloud identity management over a REST-ful HTTP service.
See: 
 * [Introduction to SCIM](Intro-to-SCIM.md).
 * [SimpleCloud SCIM Information](https://simplecloud.info). 

In SCIM, objects are called `Resources` which have an identified schema. Like XML, a SCIM Schema describes an object,
the attributes contained, along with their syntax, mutability, etc. For example a username is usually unique across 
a domain. Unlike XML, SCIM schema is not used as a strict enforcement mechanism. After-all JSON is just JSON. 
However Schema definitions help inform parties on how to parse and use data discovered in an endpoint. These can be 
discovered using the `/Schemas` endpoint. To help SCIM protocol clients understand what resources types are 
available, SCIM servers provide and endpoint called 
`Resourcetypes` that lists the resources available on the server.

### JSON and Schema? What?
At the time of writing the SCIM protocols, REST-ful APIs were in vogue. One of the observations of the SCIM Working 
Group, is that SCIM was an HTTP based service that would be implemented by many different developers and 
organizations. This stood in stark contrast to services like the Facebook API. There were many client implementers 
but only 1 organization supporting Facebook's API. Unlike most APIs, SCIM needed mutual interoperability. WG members 
recognized that every SCIM service provider would likely be somewhat different. In order to make interop possible, 
the SCIM schema was developed. 

## Supply Chain Security

i2scim provides proper supply chain attestations to ensure the integrity and provenance of its builds.

*   **SBOM (Software Bill of Materials)**: A CycloneDX SBOM is generated during the build process, providing a comprehensive list of all dependencies.
*   **Build Provenance**: Artifact attestations are generated using GitHub's native support for SLSA-compliant build provenance. This allows users to verify that the artifacts were built in a trusted environment.
*   **Artifact Signing**: JARs and Docker images are attested using Sigstore, enabling cryptographic verification without the need for manual GPG key management (though GPG signing is still supported in the release profile).

How SCIM and XML are alike:
* Schema defines attributes, their syntax, mutability, optionality, visibility, etc.
* The ability to register attribute names and their meanings (with IANA).

How SCIM and XML are NOT alike:
* All SCIM messages and data are just JSON
* No schema enforcement of JSON payloads. For example, undefined attributes are allowed and free to be ignored.
* SCIM follows [Postel's Law - The Robustness Principal](https://en.wikipedia.org/wiki/Robustness_principle).
What this means in practical terms, is that SCIM protocol clients are allowed to send non-conforming messages to 
  SCIM service providers. Service providers are allowed to accept what they can understand. Likewise, in their 
  response, service providers indicate what was accepted and clients must accept the response. For example, if a 
  service provider does not support a particular attribute, the service provider is free to ignore attempts to set a 
  value for the attribute. Even though there may be a broad dictionary of attributes about all people, applications 
  are free to take what they need. 

  
