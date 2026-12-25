# What end to end contact alerting still needs (25 December 2026)

This is a short review of the path from a check-in that nobody answers to a real person's
phone showing the alert. Everything below the line "built" runs today in the Firebase emulator
or in JVM tests with synthetic households. Nothing has been deployed and no real alert has been
sent.

## Built and tested

| Step | Where | Evidence |
|---|---|---|
| Verification gate, check-in, cancel window | `detection/` | JVM tests |
| Personalised check-in duration and countdown state | `checkin/` | `CheckInTest` (11) |
| Saved state, recovery after process death and reboot | `incident/` | 0017, JVM and emulator tests |
| Signed report and durable outbox | `incident/` | `ReportContractTest`, backend contract test |
| Signed heartbeat for the watchdog | `incident/HeartbeatReporter.kt` | `HeartbeatReporterTest` (6), backend contract test (2) |
| Ingestion, merge, fan out, tiers, claim, release, resolve, watchdog | `backend/functions` | emulator suites |
| In process demonstration of the tiers | `incident/SimulatedEscalation.kt` | `SimulatedEscalationTest` (5) |

## Missing, in the order they block

1. **A real Firebase project.** Billing is postponed. Until it exists there is no transport, so
   `UnconfiguredTransport` keeps every report in the outbox. Region and App Check are decided
   at the same time (`docs/deployment/firebase-deployment-guide.md`).
2. **The protected app's callable transport.** A small class that calls `ingestIncident`,
   `resolve` and `heartbeat` through the Firebase Functions SDK and maps its errors onto
   `TransportResult`. It cannot be tested meaningfully without a project or the functions
   emulator, and adding the Firebase SDK to the protected app is a dependency decision, so it
   is not written yet.
3. **Registration and sign-in on the protected phone.** `registerDevice` exists on the
   backend; the phone has the keystore signer but no screen to join a household. Needs a sketch.
4. **Heartbeat scheduling.** The reporter exists but nothing calls it each minute yet. It
   belongs on the service's heartbeat, and changing the service changes the APK that L1 must
   run on, so it waits until L1 is done.
5. **Responder screens.** Notification permission, sign-in, joining, and the alert itself. Need
   sketches. Without the alert screen the "opened" receipt and the claim cannot happen on a real
   phone.
6. **Decisions still open.** 0013 (scores and the phone number field), 0015 A and B, and the F5
   fix in 0017. The F5 fix also covers the heartbeat counter: a phone that loses its store but
   keeps its device id would have every later heartbeat ignored and show as offline. That fails
   visibly, unlike F5 for incidents, but it is the same root cause.
7. **A second phone** for the responder, and E3 itself.
