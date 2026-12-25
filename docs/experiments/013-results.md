# Experiment 013 results: replication of 011

Run on 25 December 2026 on the Realme RMX3686, same APK as every session since 13 December,
with the wake lock requested, Android's battery optimisation exemption on and ColorOS "Allow
background activity" on. Auto launch stayed off. Criteria were declared before the run in
`protocol-013.md`. Raw files are under `~/Desktop/SOSwitch-Evidence/2026-12-25-exp013-lock_on/`
and match the phone by SHA-256.

## Result

| Criterion | Threshold | 011 | 013 |
|---|---|---|---|
| C1 not killed before 30 min | | pass, at least 40.1 min | pass, at least 52.6 min |
| C2 worst heartbeat delay | 5 s | 19 ms | 58 ms |
| C3 asleep at the 30 minute row | 1% | 0.00% | 0.00% |
| C4 worst accelerometer gap | 1 s | 30 ms | 40.1 ms |
| Heartbeats in the window | 31 | 31 | 31 |
| Callbacks per elapsed second | | 65.7 | 66.9 |

**013 passes, so 011 is replicated.** The last screen-off inside the window was at 10.8 min
and the service then ran for 19 more minutes in the window, well past the 5.05 minutes after
screen-off at which 008, 009 and diag-001 were killed.

## What this does and does not show

Two sessions on one phone, one build and one set of switches survived 30 minutes on battery
with the screen off and never slept. That is enough to close the short troubleshooting phase,
as the protocol declared. It is not E1. It says nothing about other brands, about runs longer
than 40 minutes, about Doze, which never engaged, or about battery cost, which the gauge
cannot resolve over 30 minutes.

It also confirms the limit that decision 0019 addresses. Heartbeat 41, at 40.0 min, is the
only row in which the lock was not held, because the experimental 40 minute timeout expired.
Any longer run with this build would measure that timeout rather than the phone.

## Next

The short phase is closed. Longer runs follow decision 0019's stages, starting with L1 at two
hours once the lease is built.
