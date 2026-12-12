# 0005 — Personal routine history and histograms never leave the device

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya (product owner), 12 December 2026
- **Resolves:** a self-contradiction in the architecture PDF

## The contradiction

The revised architecture states two incompatible things about M5's data.

Part V, the model table, M5 row:

> Routine model — Runs on: **Phone, synced to backend** — Per hour-of-week empirical
> distribution of "time since last activity"

Part XIII, the privacy inventory:

> Routine histograms — Where it lives: **Phone** — Leaves the device? **No** —
> Retention: **Until reset**

One says the histograms sync to the backend; the other says they never leave the
phone. Both are in the same document.

## Decision

**The privacy inventory wins. Personal routine history, and every personal
statistical distribution derived from it, stays on the device.** Nothing about an
individual's hour-by-hour habits is transmitted, and no backend collection for it is
built.

This covers raw `RoutineObservation` records, per-bin aggregates and histograms, the
estimated percentiles, and any pooled or smoothed baseline derived from them.

## Why

- **It is the stricter of the two readings.** Where a specification contradicts
  itself on privacy, CLAUDE.md requires choosing no unsafe behaviour. Choosing the
  looser reading would need a positive justification, and there is none.
- **An hour-of-week inactivity histogram is unusually revealing.** It describes when
  one identifiable older person is reliably asleep, out, or alone, at one-hour
  resolution across the week. That is close to the worst kind of data to centralise
  for this user group, and the harm if it leaked is concrete.
- **UAE health-data context.** Part I names Abu Dhabi as the first test market, and
  decision D8 already records that there is no Google Cloud region in the UAE and that
  production hosting is unresolved. Not collecting the data avoids the question
  entirely.
- **Nothing needs it server-side.** The backend's jobs in Part X are routing,
  escalation timers and the silent-device watchdog. None requires the histogram. The
  inactivity decision is made on the phone, like every other detection decision.
- **It costs nothing to decide now.** No code transmits anything today, so this is a
  constraint recorded before any implementation, not a retraction afterwards.

## Alternatives considered

1. **Sync for backup, so history survives a lost phone.** Rejected. The benefit is
   convenience on device replacement; the cost is centralising the most sensitive
   derived data in the product. A cold-start policy is needed for new users anyway
   (see 0001), so a replaced phone can use the same path.
2. **Sync a coarsened or differentially private summary.** Rejected for the
   competition build as unnecessary scope. It remains open as a *Future* item if a
   real need appears.
3. **Sync for cross-household model training.** Rejected. D10 already fixes M5 as a
   personal statistical model rather than a trained one, so there is no training that
   would consume pooled data.

## Consequences

- The `:data` module's routine storage is local only. No Firestore collection, no
  WorkManager upload job, no field in the incident payload carrying routine history.
- An incident summary may state the *reason* a check-in started, for example "no
  movement for 2 h 10 min, longer than usual for this time of week". It must not carry
  the histogram, the distribution or the threshold.
- Device replacement loses the history. Accepted: the routine pathway reports itself
  unavailable until enough history exists again, which 0001 requires anyway.
- CLAUDE.md's note that "PDF M5 table mentions sync, conflicting with privacy
  inventory" is now resolved and should reference this record.

## Revisit if

A household asks for history to survive device replacement *and* a privacy-preserving
mechanism has been designed, reviewed and written down first. Not before.
