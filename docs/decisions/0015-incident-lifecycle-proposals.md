# 0015. Incident lifecycle: reassignment after an ETA expires, and late reports

**Date:** 15 December 2026
**Status:** proposed and **awaiting Aanya's decision**. Nothing in sections 3 and 4 is
implemented. One defect found while investigating was fixed (section 2).
**Architecture:** Part X.2 and X.3 (escalation, claim, release, ETA watch), X.4 (tell the
person only after a real claim), XII.3 (merge window of 120 s)
**Follows:** decision 0012 section 4, items 1 and 2

## 1. What the backend does today

Three tests in `test/emu/lifecycle-open-questions.test.ts` pin the current behaviour so it
can be seen rather than described.

1. **After an ETA expires, nobody can take over.** The incident stays claimed by the
   silent responder and everyone else is alerted. A second responder who then says
   "I'm going" is only recorded as also going. Their ETA is not watched, and the
   protected person is never told that someone else is coming.
2. **After that single expiry alert, nothing else ever happens.** An hour later the
   incident is still claimed by someone who has not confirmed anything, and no timer
   remains.
3. **A report more than 120 s after an incident opened starts a second incident.** Both
   stay open at once and the circle is alerted twice for the same person.

A related gap: when a responder marks "arrived", only the protected person is told. The
other responders who were re-alerted after an expiry are not told they can stand down.

## 2. Defect fixed during the investigation

The second test above first failed for a different reason. An ETA task delivered twice,
which Cloud Tasks allows, raised the incident again and alerted the whole circle a second
time, which broke the "safe to run twice" rule in 0012 section 3.6. The backend now
records the claim version whose ETA has expired and ignores a repeat. A regression test in
the incidents suite sends the same ETA task twice and checks that one fan-out happens.

## 3. Proposal A: safe reassignment after an ETA expires

The principle stays as 0012 chose it: an expired ETA never releases the claim by itself,
because telling the person that nobody is coming while someone may be at the door is the
worst outcome. What changes is that somebody else can take over cleanly.

| Situation | Proposed behaviour |
|---|---|
| ETA expires | unchanged: everyone eligible except the primary is alerted, the claim stays |
| Another responder says going after the expiry | they become the primary, with a new claim version and their own ETA watch. The original becomes "also going" and the timeline records `reassigned`. The person is told the new name and ETA |
| Several say going at once after the expiry | the claim transaction already makes exactly one primary, and the others are recorded as also going |
| The original responder answers late with a new ETA after a takeover | recorded as also going with their ETA, without taking the claim back, so the claim cannot bounce between two people |
| The original responder arrives after a takeover | accepted, because they said they were going. `arrivedBy` records who arrived |
| Anyone arrives | the protected person **and** every alerted responder are told, so the others can stand down |
| Nobody takes over after an expiry | one reminder to the primary asking them to confirm, after a configurable interval (10 minutes is an illustrative starting value, to be set with users). No automatic release |

New tests: takeover after expiry, a concurrent takeover race, a late ETA from the
original, arrival by the original after a takeover, stand-down messages, the reminder
timer firing once and being safe to run twice.

## 4. Proposal B: reports that arrive while an incident is open

There is one protected person per household, so a report from any of their phones while
an incident is still open concerns the same person. The 120 s parameter keeps its
architectural value but its meaning becomes the window in which a report is treated as the
same detection.

| Report arrives | Proposed behaviour |
|---|---|
| Within 120 s of opening | unchanged: merged silently into the open incident |
| Later, while the incident is open, as `explicit_help` | merged, and an update tells everyone alerted that the person asked for help again. No second incident and no new escalation round |
| Later, while open, from any other trigger | merged as continuing evidence, recorded on the timeline, no push |
| After the incident was resolved | a new incident, because the earlier one was closed with an outcome |
| The same report retried | unchanged: the idempotency key returns the original result |

New tests: each row above, plus a report racing a resolution so that it either joins the
open incident or opens a new one, but never both.

## 5. What this does not change

The verification gate on the phone, the six delivery events, the escalation timings and
every architecture parameter stay as they are. The reminder interval in proposal A is a
new configurable value, not a change to an existing one.

## 6. Decisions needed

1. Accept proposal A as written, or keep the current behaviour after an ETA expires.
2. Accept proposal B, or keep the architecture's literal 120 s rule that starts a second
   incident.
