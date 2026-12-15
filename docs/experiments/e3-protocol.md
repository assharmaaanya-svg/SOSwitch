# E3 — Notification delivery to a responder phone in Doze: protocol

**Prepared:** 15 December 2026. **Status: PREPARED, NOT RUN.** No real notification has
been sent. Every number in §2 is a target from the architecture, not a result.

**Architecture:** Part XVII, E3 (feasibility gate); Part X.2–X.3 (escalation, message
states); Part VIII.5 (high-priority FCM must produce a visible notification); Part
XII.3 (`fanOut`, `receipt`).

## 1. Question

Does a high-priority FCM data message reach a responder's Android phone, and produce a
visible notification, quickly and reliably **while that phone is in Doze**?

If not, the backend's escalation timers cannot be trusted, and the architecture says the
voice-call fallback (E8) becomes required rather than a stretch feature.

## 2. Targets (architecture XVII; declared before any data)

| Quantity | Target |
|---|---|
| Sends | 50 |
| Median delivery latency, over all 50 sends | ≤ 5 s |
| P90 delivery latency, over all 50 sends | ≤ 15 s |
| Lost | 0 |

**A lost send** is one with no receipt from the phone within the settle period (§5.6:
20 minutes after the last send; the alert TTL is 15 minutes). A send FCM refused, or
that never left because of a transport error, also counts against "zero lost": the
reader of an alert does not care which part of the chain dropped it. The analysis
reports the three causes separately.

**Lost sends are not removed from the percentiles.** They enter as +∞, so the median and
P90 are over every send. If more than 5 of 50 are lost, the P90 is "not reached".

## 3. What is measured, and what is not

The backend records six separate events per alert (`backend/functions/src/model.ts`).
E3 measures the one that matters for escalation: **dispatch → device receipt**. It also
records whether the phone posted a visible notification.

It does **not** measure whether a person saw the notification, how long a responder takes
to act, or anything about the protected person's phone. A notification "posted" is put
on screen; that is not proof anyone looked.

## 4. Measuring latency across two devices without trusting either clock

The server and the phone have different clocks. A phone's wall clock can be seconds or
minutes off, and can jump. Subtracting a server time from a phone time would put that
error straight into the result.

So no subtraction mixes clocks:

- **U** = server time the receipt arrived − server time of dispatch. Both server clock.
- **H** = phone `elapsedRealtime` when the receipt was uploaded − when the message was
  received. Both phone clock. `elapsedRealtime` counts through deep sleep and cannot be
  set by the user, unlike the wall clock.
- **L = U − H.**

U contains, in order: the true delivery latency, the time the phone held the receipt
before uploading (H), and the receipt's upload transit. Removing H leaves

    true delivery latency = L − upload transit ≤ L

**L is an upper bound.** It is conservative: if L meets a target, the true latency does.
If L fails a target, the true latency might still meet it, and the report says so; it
does not then claim the target was met.

Why H matters: under Doze, the phone may receive the push at once but be slow to get
network for the receipt upload. Without subtracting H, that upload delay would be
counted as delivery latency.

**Secondary estimate, never used for the targets.** The phone may also send its wall
time at receipt, with clock-offset probes (`timeSync`, Cristian's method: offset =
server − (t0 + t3)/2, uncertain by ±(t3 − t0)/2). The analysis reports this separately,
with its uncertainty, as a cross-check on L.

## 5. Procedure (physical devices; needs Aanya's approval before any step that sends)

### 5.1 Prerequisites that need Aanya

1. A real Firebase project on the Blaze plan (decision 0012 §6). This incurs no charge at
   E3's scale but needs a billing account, which is Aanya's decision.
2. The responder app built with that project's configuration, on a **second** phone. The
   realme RMX3686 is the protected-person test phone and stays out of E3.
3. A demo household with that phone's account as a tier-1 responder.
4. `gcloud auth application-default login` on the laptop, so the driver uses the
   Admin SDK without a key file.

### 5.2 Conditions, held constant and recorded

- Responder phone: model, Android version, OEM skin, app version — recorded.
- SOSwitch responder app **not** exempt from battery optimisation (the realistic case).
- Wi-Fi on, same network throughout; mobile data state recorded.
- Battery ≥ 50 %. A charging phone does not enter Doze, so the phone is told it is
  unplugged (below) while USB stays connected for the adb checks.
- Screen off, phone stationary, no interaction.
- **Doze forced** with adb, following Android's documented Doze test (architecture XVII:
  "forced into Doze (adb Doze commands)"), then verified, before the first send:

      adb shell dumpsys battery unplug
      adb shell dumpsys deviceidle force-idle
      adb shell dumpsys deviceidle get deep        # must print IDLE

  This changes device state and needs Aanya's approval. Undo afterwards:

      adb shell dumpsys deviceidle unforce
      adb shell dumpsys battery reset

  Forced Doze is the condition E3 specifies, but it is not the same as Doze reached
  naturally after an hour on a table; OEM skins may also behave differently. Record
  `dumpsys deviceidle get deep` again at the end of the run.

### 5.3 Before the run

- Record the conditions above in `<evidence>/conditions.txt`.
- Run three `timeSync` probes from the phone and save them as `timesync-before.json`.

### 5.4 Run

    node backend/functions/lib/tools/e3-driver.js --project PROJECT \
      --household HOUSEHOLD --target RESPONDER_UID --n 50 --interval-s 60 \
      --settle-s 1200 --out ~/Desktop/SOSwitch-Evidence/<date>-e3-run1 --confirm-real-sends

One send per minute, so each send finds the phone back in Doze rather than still awake
from the last one. The driver refuses to run without `--confirm-real-sends`, refuses a
`demo-` project, refuses an output folder that already holds a run, and the backend
refuses any household not in demo mode.

### 5.5 During the run

Do not touch the phone. Note anything that happens to it (a call, a screen wake) with
the time, in `deviations.txt`. Do not stop the run because a trial looks lost.

### 5.6 After the run

The driver waits 20 minutes for late receipts, then exports `trials.json` and writes
`SHA256SUMS.txt`. Then: `timesync-after.json`, and the two undo commands in §5.2.

### 5.7 Analysis

    python3 -I backend/e3/analyse_e3.py <evidence>/trials.json --timesync <evidence>/timesync-before.json

Read the WARNINGS first. Any received trial that does not report device idle means that
trial was not measured in Doze.

## 6. What one run can and cannot show

- 50 sends with 0 lost bounds the loss rate below **5.8 %** (exact 95 %; rule of three
  6 %). It does not show the rate is zero, and a responder who misses one alert in 20 is
  not acceptable. The report prints this bound every time zero loss is observed.
- One phone, one network, one evening. Delivery depends on OEM power management, so E3
  should be repeated on a second brand before the result is relied on.
- **E3 is not complete until it has been run on a physical phone.** Emulator runs, dry
  runs and the automated tests exercise the pipeline, not delivery.

## 7. Infrastructure prepared (15 December 2026)

| Piece | Where | Verified by |
|---|---|---|
| Trial send, demo-only, written before sending | `backend/functions/src/services/e3.ts` | emulator tests |
| Receipt callable, target-only, first kept | same, `e3Receipt` | emulator tests |
| Clock-offset probe | same, `timeSync` | wiring loaded in emulator |
| Driver with raw evidence and checksums | `backend/functions/tools/e3-driver.ts` | emulator dry run |
| Analysis | `backend/e3/analyse_e3.py` | 11 tests on synthetic records |
| Responder-app receipt capture, notification, upload worker | `responder/` (0012 Addendum A) | 9 JVM tests, Lint, assembles; **never run on a phone** |
| Responder screens: notification permission, sign-in, joining a household | — | **not built: awaits Aanya's sketch** |
