# Bulk requests are ordered, checked for known failures, then run

A Bulk request (RFC 7644 §3.7) is handled in three steps. The server first
orders the operations so that no Bulk reference points forward. It then examines
every operation for known failures before the first one runs (check-first). Only
then does it run them, checking an operation a second time when an access rule
depends on a value that a Bulk reference stands for. We chose this so that a
client that sends `failOnErrors` gets a request that is either not started or
stopped only by something that could not be known in advance, and so that Bulk
works under access rules at all (#117).

## Status

accepted

## The rules

- **Known failures.** An operation is a known failure when the caller's access
  rules refuse it, it is malformed, its Bulk reference names no operation of the
  request or names one that creates no resource (a PUT, PATCH or DELETE), it is part of a reference loop, or its defining operation is itself a
  known failure. A dependent operation counts as its own error.
- **Nothing runs.** When the client sent `failOnErrors` and the known failures
  reach it, no operation runs, including those ahead of the failed ones. The
  response lists only the failed operations. Without a client `failOnErrors`,
  the other operations run and each known failure reports its own error.
- **Ordering.** Operations keep the order the client sent. A defining operation
  is moved to just ahead of its first dependent operation only when a reference
  would otherwise point forward. The response lists entries in the client's
  order. Operations that were not run are left out of the response.
- **Statuses.** Each entry has the status the operation would have had as a
  single request. A reference loop is `409` for every operation in it and for
  those that depend on it. Any other dependent operation whose defining
  operation failed is `400` `invalidValue`.
- **Check twice.** When a rule's filter reads an attribute that holds a Bulk
  reference, or the operation's path is a Bulk reference, the first check covers
  what needs no real id (resource type, right, attributes named) and leaves the
  rest undecided. The full check runs again once the reference is filled in. A
  refusal then is a `403` that counts as a runtime failure; operations already
  run stay applied.
- **Repeated `bulkId`.** Two operations that define the same `bulkId` refuse
  the whole request with `409`. Any number of operations may refer to one
  `bulkId`.
- **Path references.** A PUT, PATCH or DELETE may target a resource created in
  the same request with a path such as `/Groups/bulkId:g1`. The RFC neither
  requires nor forbids this; it is an i2scim extension.
- **Server cap.** `scim.bulk.max.errors` stops a request part-way once that many
  runtime failures have occurred. Known failures do not count toward it, so the
  cap never causes "nothing runs". It defaults to `0` (off). The client's
  `failOnErrors` counts known failures from the start and runtime failures as
  they occur; when both limits are set, whichever is reached first stops the
  request.

## Considered Options

- **Count only access refusals up front** (the first implementation). With
  `failOnErrors=1`, a refused operation stopped the request before it started
  but a malformed one left earlier operations applied. A client cannot tell why
  two errors known equally early are treated differently.
- **Apply the server's error limit when the client sends none.** RFC 7644 says
  that without `failOnErrors` the server continues through all operations. A
  default limit of 5 would stop a 1,000-operation request at its fifth error.
- **Refuse forward references.** Simpler, but RFC 7644 §3.7 lets the server
  reorder operations and §3.7.1 expects references in either direction.
- **Resolve reference loops** by creating each resource without the looping
  reference and filling it in afterwards. One client operation becomes two
  writes: a resource briefly exists in a state the client did not ask for, two
  change events are published, and a failed second write leaves the first
  applied. RFC 7644 §3.7.1 permits `409` instead.
- **Decide access once, up front.** A rule whose filter reads a referenced value
  would see the text `bulkId:…` and refuse an operation the resolved value
  would allow.
- **Treat a repeated `bulkId` as a per-operation failure.** Rejected: every
  reference to it is ambiguous, so the request as a whole cannot be trusted.

## Consequences

"Nothing is partly applied" holds for known failures only. A runtime failure,
including a refusal on the second check, can arrive after earlier operations
have run. A request with no forward reference runs exactly in the order sent,
so a client that relies on order for a reason the server cannot see (delete a
user, then create one with the same `userName`) is not disturbed. Path
references are not portable to other SCIM servers and the documentation says
so. No attempt is made to resolve reference loops, which falls short of the
RFC's "MUST try"; the documentation says so.
