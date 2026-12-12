# 0007 — M5 uses a configured home time zone for indexing and monotonic time for durations

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya, 12 December 2026 (M5 review item 1)
- **Specified in:** `docs/specs/m5-routine-model-v2.md` §3

## Decision

- A **configured home time zone**, set at onboarding, assigns observations to local dates
  and hour-of-week bins. The device's *current* zone is never used for indexing.
- **Monotonic time** (`SystemClock.elapsedRealtime`, per Part VI.7) measures every
  elapsed duration. Wall-clock time is used only for indexing.
- **Historical observations are never silently reinterpreted.** Each stores the home-zone
  offset in force when recorded. If the home zone changes, observations under the old
  offset are marked and excluded, not re-indexed.
- Reboot, wall-clock adjustment, DST transitions and missing anchors are each handled
  explicitly, and each excluded case is stored with its reason.

## Why

Part VI.7 already requires monotonic time for deadlines, so a clock or zone change cannot
skip a countdown. The same argument applies to inactivity durations, which are the
quantity M5 measures.

Indexing is the opposite case: an hour-of-week bin is a *human* concept — "Tuesday
morning" — so it must follow the person's habitual local time, not the device's. A person
who travels still has a Tuesday-morning routine at home. Using the device's current zone
would silently re-label their whole history on landing.

Excluding rather than re-indexing after a zone change is the conservative choice. A naive
re-index would shift every past observation by the offset difference, mixing hours that
were lived at different times of day. The cost is discarding data after a permanent move.
That is accepted: inventing a baseline is worse than being honestly unarmed, and §5.2's
staging already reports an unarmed pathway truthfully.

DST deserves its own note because the UAE does not observe it, so the first market cannot
reveal a bug here. Under a DST zone, a spring transition leaves a bin with no occupancy
that date, and an autumn transition gives one date two occupancies, of which the first is
kept so that "one observation per bin per date" holds. Both transition days are
additionally excluded, because a 23- or 25-hour day is not a representative day.

## Revisit if

A household moves permanently and the discarded history proves to matter, or the product
is taken to a market that observes DST.
