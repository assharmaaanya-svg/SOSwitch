# 0014. Notification retries, duplicates and receipts

**Date:** 15 December 2026
**Status:** implemented and tested in the emulator; nothing sent to a real phone
**Architecture:** Part VIII.5 (receipt before notification), X.2 and X.3 (escalation and
message states), XII.3 (fan-out)

## The problem

Firebase Cloud Messaging has no idempotency key. If the backend sends an alert and then
fails before writing down that FCM accepted it, nothing in the system can tell whether
the phone received it. Decision 0012 already chose at-least-once delivery because a lease
that drops an alert is worse than a duplicate, but it left two questions open: how a
retry avoids alerting people who were already reached, and how a duplicate that does
reach a phone is kept from alerting the responder twice.

## Two weaknesses confirmed by tests before the fix

Five new tests in `test/emu/notifications.test.ts` were written first and run against the
unchanged code, and all five failed.

1. **A retried release fan-out re-alerted everyone.** After a release, if one member's
   send hit a transport outage, the platform's retry sent the release alert again to
   every eligible member, including those who already had it. The test saw three sends
   where one was owed. The earlier outage fix in 0012 only covered the first round.
2. **A crash between FCM accepting and the backend recording left no trace.** The retry
   treated the member as never alerted, sent a second push that the phone could not tell
   apart from a new alert, and nothing counted it.

## What changed

**Backend idempotency.** Every incident alert now carries a message id derived from the
household, incident, fan-out round and member, so it is identical on every retry of one
round and different for a new round such as a release or an ETA expiry. Before sending,
the backend writes the id as `pendingMessageId`. After a definite result it records
`lastMessageId` and clears the pending id. A retry skips any member already settled for
this round's id, and when it finds the id still pending it sends the same id again and
adds one to `ambiguousResends`. A transport error also leaves the id pending, because the
request may have reached FCM before the error. Nothing is hidden: `dispatchCount` and
`ambiguousResends` show exactly how many pushes each member may have received.

**Phone deduplication.** This is a separate mechanism, because the backend cannot stop
FCM delivering two copies. The responder app parses the id and keeps the last 256 it has
seen in its own storage. A copy is dropped before any receipt is queued or notification
posted, since the first copy already produced both. A new round has a new id, so a real
re-escalation is never mistaken for a copy. A backend that predates the id sends none and
every message is shown, which is the safe direction.

## Receipts, reviewed

| Case | Behaviour | Where it is tested |
|---|---|---|
| The same receipt twice | the first time is kept and the repeat returns `recorded: false` | incidents, receipts test |
| Receipts out of order | each keeps its own server time and none fills in another | incidents, receipts test |
| A delayed receipt after a later dispatch | the first `deliveredAt` for that member and incident stands, so a receipt for an earlier copy cannot be confused with a later one being missing | by construction |
| A receipt after resolution | recorded and marked `afterResolution`, because it is still evidence of delivery for E9 | incidents, resolution test |
| A receipt for someone else or for an alert never sent | refused | incidents, receipts test |
| A receipt for a resent copy the phone dropped | never sent, because the phone drops the copy before queuing receipts | responder, SeenMessagesTest |

The six delivery events stay separate fields: dispatched, accepted by FCM, delivered,
notification posted, opened and responded.

## Limits

These are emulator tests with a scripted transport. They show the backend's bookkeeping
and the phone's logic behave as designed. They do not show what FCM does with two copies
in Doze, how often a real lost response happens, or that the phone's store survives every
kind of process death. The 256 id bound assumes resends happen within minutes, which is
true of the platform's retry, but it is an engineering choice rather than a measurement.

## Tests

Emulator 59 (5 new), responder 14 (5 new: four for `SeenMessages`, one for parsing the
id), all passing.
