# 0013. Medical notes removed from the competition prototype

**Date:** 15 December 2026
**Status:** approved by Aanya on 15 December 2026 and implemented the same day
**Architecture:** Part XII.2 (private profile), Part XIII (privacy inventory, minimisation)
**Answers:** decision 0012, section 6 item 4

## Decision

The restricted profile now holds only the address and the access notes, because those
are what a responder needs to reach the person and get in. Medical notes are gone from
the data contract, the backend functions, the tests and this documentation.

The architecture lists medical notes as optional and access-controlled, and the backend
already limited them to an open incident. Aanya decided that the prototype should not
hold them at all, because they were the most sensitive field on the backend, nothing in
emergency coordination depends on them, and the safest data to protect is data that was
never collected.

## How it was implemented

- `setProfile` accepts only `address` and `accessNotes`. A request that still sends
  `medicalNotes` is refused with `invalid-argument` instead of being silently dropped, so
  an out-of-date client fails visibly rather than believing it saved something.
- Every save also deletes any `medicalNotes` field stored before the change, so an older
  profile does not keep the data indefinitely.
- `readProfile` only ever returned the listed fields, so a leftover value could not have
  leaked, and a test now checks that directly by seeding one.
- The security rules did not need to change, because clients can neither read nor write
  the profile document at all. The two rules tests that used `medicalNotes` as an example
  field now use `accessNotes`, and still fail as they should.

Tests: the household suite gains one test (refused on save by the protected person and by
an admin, never returned, removed by the next save). Households 13 and rules 9 all pass
in the emulator.

## What the backend stores after this change

| Data | Where | Why it is needed | Who can read it |
|---|---|---|---|
| Display names, roles, tiers | `members/{uid}` | knowing who is in the circle and who to alert first | members of the household |
| Optional phone number | `members/{uid}.phoneE164` | reserved for the optional E8 voice fallback | members of the household |
| Push tokens | `members/{uid}/server/fcm` | sending the alert | server only |
| Address, access notes | `private/profile` | reaching the person and getting in | protected person and admins, and a responder only during an open incident they were alerted to |
| Incident state, timeline, evidence summary | `incidents/` | coordinating the response and the E9 evaluation | members of the household |
| Device public key and coverage events | `devices/` | proving which phone is reporting and telling the circle when monitoring stops | members of the household |
| Audit trail | `audit/` | showing who changed membership or read the profile, never contents | protected person and admins |

Routine history and raw audio never reach the backend (decision 0005 and Part XIII), and
no function accepts either.

## Two things found while writing the inventory

1. **The evidence summary includes the log likelihood ratio.** Decision 0012's table says
   the summary keeps type, score and group with "no LLR", but `validate.ts` requires and
   stores `llr`. It is a model output rather than personal data, and it is useful for the
   E9 replay, but the record and the code disagree. Decision 0012 cannot be rewritten, so
   this record notes the discrepancy. Whether to keep it is Aanya's call.
2. **The phone number has no current use.** It exists for the E8 voice fallback, which is
   a stretch feature that has not been built. It is optional and nothing requires it. If
   E8 is cut, the field should go the same way as medical notes.
