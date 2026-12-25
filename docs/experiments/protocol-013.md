# Experiment 013: direct replication of 011

Declared on 25 December 2026, before any 013 data existed, and committed before the session
started. Approved by Aanya on the same day.

## 1. Purpose

011 was the first lock-on session to survive on battery with the screen off, and it passed
all four criteria (`011-012-results.md`). One run should not carry that conclusion, so 013
repeats it exactly. If 013 passes, the short-duration troubleshooting phase that began with
006 is closed, and the configuration moves on to longer tests.

## 2. Identical to 011

| | 011 | 013 |
|---|---|---|
| APK | 2026-12-13 19:02:51 | same, checked before arming |
| Label and arm | `exp011-lock_on`, lock requested | `exp013-lock_on`, lock requested |
| Battery optimisation exemption | on | on, checked from the data |
| ColorOS allow foreground / background / auto launch | on / on / off | same, checked by screenshot before arming |
| Planned length, heartbeat, denominator | 30 min, 60 s, 31 | same |
| Battery at start | 91% | at least 40% |
| Placement and handling | face up on the still table, no interaction | same |

There is no paired lock-off arm. 012 already showed that the lock-off configuration sleeps
with this switch on, and nothing about the replication question depends on it.

## 3. Criteria

The four criteria of `protocol-009-010.md` section 3 and `protocol-011-012.md` section 3,
unchanged: C1 not killed before 30 min, C2 worst heartbeat delay 5,000 ms or less, C3 time
asleep 1% or less, C4 worst sensor gap 1,000 ms or less, read with `--window-minutes 30`.
The invalidity rules are unchanged, including the screenshot check that no Battery usage
switch has moved.

## 4. Outcomes

| 013 | Reading |
|---|---|
| passes | 011 is replicated; close the short-duration phase and move to the longer test plan in decision 0019 |
| fails C1, killed 4.5 to 5.5 min after screen-off | the switch did not hold, or 011 was lucky; investigate before any longer test |
| fails any criterion another way | report it and investigate; do not close the phase |

Two passing runs on one phone are still not E1. They establish only that this configuration
survives half an hour.

## 5. Deviation log

| Field | 013 |
|---|---|
| Date and start time (GST) | |
| Stop time (GST) | |
| Battery at start / end | |
| Battery usage switches before arming (screenshot) | |
| Exemption recorded on in every row? | |
| Screen locked from (elapsed) | |
| USB disconnected from (elapsed) | |
| Any interaction during the run | |
| Unattended screen wakes | |
| Survival status and time | |
| C1 / C2 / C3 / C4 | |
| Session UUID | |
| SHA-256 verified on retrieval? | |
| Other deviations | |
