# Physical device testing checklist

**Prepared:** 15 December 2026. This is a living document.
**Purpose:** when a phone is available again, nothing is improvised. Each section says what
it needs, what must not be changed, and how the evidence is kept. Nothing here has been run on
a physical phone since experiment 007 was started on 13 December.

The helper `tools/device/session.sh` handles the commands. It only reads from the phone,
apart from `arm`, which launches the app with the protocol's extras. It never changes a
setting, installs or stops the app, or writes over an evidence folder that already has files.
It was dry run end to end on the Android emulator (see the failure mode audit, section 6),
which shows the commands work, not that the Realme behaves the same.

## 0. Every time the Realme is connected, before anything else

1. Run `tools/device/session.sh check` and confirm exactly one device is listed.
2. **Save the termination history first**, before starting, stopping or installing anything,
   because Android keeps only a short history and a new session can push old records out:
   `tools/device/session.sh retrieve ~/Desktop/SOSwitch-Evidence/<date>-reconnect`.
   This also pulls and checksums every heartbeat and transition CSV, including session
   `15e1f85b`, the 007 run started on 13 December.
3. Analyse what came back with `python3 -I tools/analyse_heartbeats.py <folder>/no_backup
   --planned-minutes 30 --exit-info <folder>/exit-info.txt` and read the warnings before
   quoting anything. Decide with Aanya whether `15e1f85b` is a valid 007 arm under the
   protocol's conditions. It must not be assumed to be one.

## 1. Experiments 007 and 008 (paired wake lock comparison)

Protocol: `docs/experiments/repeat-protocol-007-008.md`, including Amendment A (survival
time). Declared before any data: 30 minutes per arm, 60 s heartbeat, 31 heartbeats, primary
outcome `sleep_ms / elapsed_ms`, survival time reported first.

**Do not reinstall the app.** The protocol requires the same APK for both arms. The APK on the
Realme is the schema v4 build of 13 December. The monitoring code has not changed in behaviour
since then (the only later edit to `ProtectionService` was comments, checked by stripping
comments and comparing), but the current build adds WorkManager and Room, whose start up
writes a database into the same `no_backup` folder. Keeping the installed APK avoids that
second difference. Confirm `app_last_update` in the `check` output is the 13 December install.

For each arm, 007 first:

| Step | Who | Command or action |
|---|---|---|
| record conditions | Claude | `session.sh check <arm folder>` (battery at least 40%, both arms within 10 points, saver off, same optimisation setting) |
| arm | Claude | `session.sh arm exp007` (or `exp008`) |
| start | Aanya | press Start Test Service |
| confirm the arm | Claude | `session.sh verify-arm` shows the right label and `lock_requested` 0 for 007, 1 for 008 |
| measurement window | Aanya | unplug USB, lock the screen, phone face up and still, no touching for 30 minutes |
| setup and retrieval | both | the minutes before the lock and after reconnecting are setup and retrieval, not deviations; the transitions file records when each happened |
| reconnect | Aanya | plug in after 30 minutes |
| retrieve | Claude | `session.sh retrieve <new arm folder>` before stopping anything |
| stop | Aanya | press Stop Test Service |
| wait | both | at least 10 minutes before the next arm |

Analyse each arm with `--planned-minutes 30 --exit-info`, then compare the pair over the
shorter arm's survival with `--window-minutes`. One pair cannot show causation.

## 2. E1 background reliability (not started)

Needs: the 007/008 result, because it decides whether the wake lock belongs in the E1
configuration; at least two brands (target three); 72 hours per device including a reboot and
battery saver; Aanya's approval for each device setting that is recorded. Target from
Part XVII: at least 99% heartbeat coverage after onboarding, with the watchdog noticing gaps.
The watchdog side needs the Firebase project.

## 3. E3 notification delivery (blocked on the Firebase project)

Needs: a Firebase project with billing (`docs/deployment/firebase-deployment-guide.md`), the
responder app built with the project's values in `local.properties`, a second physical phone
for the responder, and the responder screens for notification permission and joining a
household (waiting on Aanya's sketch). Procedure: `docs/experiments/e3-protocol.md` section
5. Targets unchanged: 50 sends in Doze, median at most 5 s, 90th percentile at most 15 s,
none lost.

## 4. Incident persistence on a real phone (needs approval to install)

These checks need the current build, so they come **after** 007 and 008 are finished, and
installing it needs Aanya's approval.

1. Run the instrumented tests on the Realme: `./gradlew :app:connectedDebugAndroidTest`
   (7 tests; on the emulator they all passed). This checks Room and the hardware keystore on
   the real device.
2. Once `ProtectionService` is wired to the pipeline (it is not yet, see audit F1): force a
   check-in with synthetic evidence in demo mode, kill the process with `adb shell am kill`,
   restart the app and confirm the deadline was kept; then repeat with a reboot and confirm
   the window reopened once. No real contacts, no real transport.

## 5. Evidence rules, every time

- Raw files go to `~/Desktop/SOSwitch-Evidence/<date>-<name>/`, never into Git.
- `session.sh retrieve` writes the device's own SHA-256 list and the local one and fails on
  any mismatch. Keep both.
- Record actual start and stop times, conditions and deviations as they happen, in the
  protocol's deviation log.
- An emulator result is labelled emulator only. A software test is never reported as a
  detection or delivery result.
