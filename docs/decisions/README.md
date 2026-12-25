# Engineering decision records

One file per decision, numbered, append-only. Never rewrite a record: if a decision
changes, add a new record and mark the old one superseded by it.

Each record states the date, the decision, who approved it, the alternatives
considered, the reasoning, the tests or evidence that hold it in place, the risks
accepted, and what would make us revisit it.

These records are the engineering history. Aanya keeps her own separate working log;
nothing here replaces it.

Architecture decisions D1-D14 live in the architecture PDF's own register (Part XXII).
Records here are numbered from 0001 and are additional to those.

| # | Decision | Status |
|---|---|---|
| [0001](0001-m5-routine-data-contract-is-inadequate.md) | M5's routine data contract is statistically inadequate and will be redesigned | Accepted; redesign specified, not yet implemented |
| [0002](0002-keep-positive-only-correlation-discount.md) | Keep the architecture's positive-only correlation discount for now | Accepted; open research question |
| [0003](0003-unify-check-in-threshold-at-2.5.md) | One uncalibrated check-in threshold of 2.5 everywhere | Accepted |
| [0004](0004-root-design-md-is-canonical.md) | The root `DESIGN.md` is the canonical design source | Accepted |
| [0005](0005-routine-history-stays-on-device.md) | Personal routine history and histograms never leave the device | Accepted |
| [0006](0006-alarm-pathway-needs-event-segmentation.md) | The alarm pathway needs beep-event segmentation, not frame counting | Accepted; design pending |
| [0007](0007-m5-time-handling.md) | M5 indexes by a configured home time zone and measures durations monotonically | Accepted |
| [0008](0008-m5-is-an-override-not-fusion-evidence.md) | M5 is an independent check-in override, not fusion evidence; `EvidenceGroup.ROUTINE` to be removed | Accepted; removal sequenced with v2 |
| [0009](0009-characterisation-test-lifecycle.md) | Characterisation tests are replaced by regression tests, never left failing | Accepted |
| [0010](0010-m5-v2-review-decisions.md) | M5 v2 direction approved for shadow mode; automatic arming is not; four mathematical corrections | Accepted |
| [0011](0011-device-session-findings.md) | Device session: system kills the foreground service at 5.1 min; schema v4; stale-arm hardening | Recorded; arming decision pending |
| [0012](0012-backend-foundation.md) | Backend foundation: server-only writes, signed device requests, six delivery events, E3 harness | Implemented; deployment decisions pending |
| [0013](0013-remove-medical-notes.md) | Medical notes removed from the prototype; backend data inventory | Implemented |
| [0014](0014-notification-retry-and-duplicates.md) | Message ids, pending send intents and phone deduplication; two duplicate-send weaknesses fixed | Implemented |
| [0015](0015-incident-lifecycle-proposals.md) | Lifecycle proposals: reassignment after ETA expiry and reports while open; duplicate ETA expiry fixed | Proposed; awaiting decision |
| [0016](0016-e3-latency-bound-verified.md) | E3 bound derived with clock drift; reboot, impossible-hold and missing-record defects fixed | Implemented; E3 not run |
| [0017](0017-incident-persistence-and-recovery.md) | Protected phone saves verification state and uploads through a durable outbox; recovery rules after process death and reboot | Implemented; reboot rule awaits review |
| [0018](0018-dedup-after-post-and-refused-resolve.md) | Responder remembers an alert only after posting it; a resolve stops waiting on a refused report | Implemented |
| [0019](0019-wake-lock-lease.md) | Replace the fixed 40 minute wake lock with a lease renewed on each heartbeat; staged longer tests | Approved with safeguards; implemented, not yet run on the phone |
