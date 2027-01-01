# i2scim — Project Context

> Stub. Fill this in as terms get resolved (the `/grill-with-docs` skill will create entries lazily).

## What this project is

i2scim is a Quarkus implementation of the IETF SCIM v2 protocol (RFC 7643/7644) where resource types and schema are loaded at startup from JSON files rather than hard-coded. See `CLAUDE.md` for the full architecture overview; this file is a glossary.

## Glossary

### SCIM event
A Security Event Token conforming to RFC 9967 (`urn:ietf:params:scim:event:...`) that describes a SCIM provisioning operation — create, put, patch, or delete. See [RFC 9967](https://www.rfc-editor.org/rfc/rfc9967.txt).

### RISC event
A Security Event Token conforming to the OpenID RISC Profile 1.0 (`https://schemas.openid.net/secevent/risc/event-type/...`) that describes an account-level lifecycle/risk change. In i2scim, RISC events are *derived from* SCIM resource state changes and are emitted only for `User` resources. Distinct from a SCIM event: a SCIM event reports the operation, a RISC event reports an account-state consequence of it.

### pre-image
The state of a SCIM resource immediately *before* an operation modified or deleted it. Used to detect what changed — e.g. an identifier's old value, or an `active` transition on a PUT. Contrast with the post-image, the state after the operation.

### Identifier Changed (RISC)
A RISC event emitted when a configured login identifier of an existing User is changed on a PUT or PATCH. The identifier attribute set is deployment-configurable (typically `userName` and `emails`); for multi-valued identifiers only the primary value is tracked (a lone value is treated as primary). Not emitted on CREATE or DELETE. The old value is conveyed in the subject when the RISC subject format is `email`/`username`/`phone`, otherwise the new value is conveyed in the payload (`new-value`) against a stable `scim`-format subject.

### RISC subject format
The `sub_id` format used for RISC events, chosen per deployment: `scim` (default — the same stable id/uri subject used for SCIM events) or `email`/`username`/`phone` (the RISC-style single-identifier subject, carrying the prior value for Identifier Changed).

### `active` transition
A change to — or the initial value of — a User's `active` attribute that yields a RISC Account Enabled or Account Disabled event. An absent `active` is treated as `true` (Enabled). CREATE always emits, reflecting the resulting `active` value. PATCH emits whenever an `add`/`replace` touches `active` (taking the new value directly) or `remove`s it (Enabled). PUT emits only on a change, detected by diffing pre-image against post-image.

### Bulk reference
A value of the form `bulkId:<name>` in one operation of a Bulk request that stands for the `id` of the resource another operation of the same request creates. The operation that carries the reference is the *dependent operation*; the one named is its *defining operation*. _Avoid_: temporary variable, temp id.

### known failure (Bulk)
A failure of a Bulk operation that can be determined before any operation of the request runs: the caller's access rules refuse it, it is malformed, its Bulk reference names no operation of the request or names one that creates no resource, it is part of a reference loop, or its defining operation is itself a known failure. Contrast with a *runtime failure*, which is found only by running the operation (for example a uniqueness conflict).

### check-first (Bulk)
The rule that every operation of a Bulk request is examined for known failures before the first one runs, and that when the client sent `failOnErrors` and the known failures reach it no operation runs. The server's own cap on errors never has this effect; it only stops a request part-way.

### reference loop (Bulk)
Two or more operations of a Bulk request whose Bulk references lead back to the first, so that none can be created before the others. A reference loop is a known failure of every operation in it.
_Avoid_: circular cross-reference, cycle.
