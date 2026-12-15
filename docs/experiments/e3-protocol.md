# E3 protocol: notification delivery to a responder phone in Doze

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
minutes off and can jump, so subtracting a server time from a phone time would put that
error straight into the result. The method below never mixes the two clocks, and section
4.2 shows exactly what it bounds and under which assumptions. This section was rewritten
on 15 December 2026 with the formal derivation (decision 0016). The quantities and the
targets did not change.

### 4.1 The quantities

Write true time as t, which neither device can read. Four events happen to one trial:

| Event | True time | What records it |
|---|---|---|
| the server dispatches the push | d | server clock, `dispatchedAtMs`, written before the send |
| the phone receives it | r | phone `elapsedRealtime`, `receivedElapsedMs` |
| the phone starts the upload that succeeds | u | phone `elapsedRealtime`, `uploadElapsedMs`, read just before each attempt |
| the server receives that upload | a | server clock, `serverReceivedAtMs` |

The true delivery latency is D = r − d, and T = a − u is the transit of the successful
upload. From the records:

- U = serverReceivedAtMs − dispatchedAtMs, both on the server clock
- H = uploadElapsedMs − receivedElapsedMs, both on the phone's `elapsedRealtime`, which
  counts through deep sleep and cannot be set by the user
- L = U − H

### 4.2 The bound and its assumptions

Model each clock over a short interval as running at a constant rate, so that an
interval of true length Δt reads as (1 + ρs)Δt on the server and (1 + ρp)Δt on the
phone, where ρs and ρp are the clocks' rate errors. Then

    U = (1 + ρs)(a − d) = (1 + ρs)(D + (u − r) + T)
    H = (1 + ρp)(u − r)

and subtracting gives

    L = (1 + ρs) D + (1 + ρs) T + (ρs − ρp)(u − r)

so

    D = [ L − (1 + ρs) T − (ρs − ρp)(u − r) ] / (1 + ρs)

**Assumptions.** (A1) T ≥ 0, because an upload cannot arrive before it was sent. (A2) The
rate errors are bounded, |ρs| ≤ rs and |ρp| ≤ rp. (A3) The receipt and the upload readings
come from the same boot of the phone, because `elapsedRealtime` restarts at a reboot.
(A4) The server stamps `dispatchedAtMs` before handing the push to FCM and
`serverReceivedAtMs` when it processes the receipt, so any server delay only adds to U.

Dropping T, which only makes D smaller, and taking the worst sign of the rate term gives
the bound the analysis uses:

    D ≤ [ L + (rs + rp) H / (1 − rp) ] / (1 − rs)

With rs = rp = 0 this is D ≤ L, the bound used until now. With realistic rates it is very
slightly larger. The analysis assumes 100 ppm for each clock by default, which is
generous for a server synchronised by NTP and for a phone crystal (`--drift-ppm` changes
it). At that rate a hold of 5 s adds 1 ms and a hold of 20 minutes adds about 0.24 s, so
drift only matters when the phone held a receipt for a long time. A run that meets the
targets only because drift was ignored would have been a false pass, and the target check
therefore uses the drift-safe value.

When A3 fails, or the hold is missing or impossible, H cannot be used. Because H and T are
never negative, a − d ≥ D, which gives a bound that needs no hold time at all:

    D ≤ U / (1 − rs)

### 4.3 What the bound includes, and why each is safe

- **WorkManager scheduling, Doze network windows and upload retries** all fall between r
  and u, so H removes them. `uploadElapsedMs` is read again before every attempt, and the
  server keeps the first receipt it accepts, whose `uploadElapsedMs` and arrival time come
  from the same request, so the pair stays consistent even when an earlier attempt's reply
  was lost.
- **A network interruption during the final upload** is inside T, which the bound keeps,
  so it can only make the result look worse.
- **Function cold starts** happen before `serverReceivedAtMs` is stamped and also sit in T.
- **A reboot between receipt and upload.** The phone now records `Settings.Global.BOOT_COUNT`
  at both moments. If they differ, cannot be read, or the elapsed reading went backwards,
  the phone sends the receipt with the hold marked unknown and gives the reason. The trial
  still counts as received, and its latency is bounded by U alone. Before this change the
  app threw an exception at that point, the receipt was never uploaded, and a delivered
  push would have been counted as lost.
- **Impossible values.** A hold that is negative or longer than U cannot happen under the
  assumptions, so the trial is flagged and bounded by U. Server times that run backwards
  cannot be bounded at all, so that trial counts as never meeting a target.

### 4.4 Losses can never be hidden

Every trial record is written before its push is sent, so a crash during sending still
leaves a record. A trial without a receipt, one FCM refused, one with a transport error and
one whose index is missing from the file all enter the median and the 90th percentile as
infinitely late, so the denominator is every send. The percentile interpolates between
two order statistics, and if either of them is infinite the result is infinite, so a loss
can never be averaged into a finite number. A percentile that lands on a loss is reported
as not reached. Tests check each of these cases.

### 4.5 Secondary estimate, never used for the targets

The phone may also send its wall time at receipt, with clock offset probes (`timeSync`,
Cristian's method, offset = server − (t0 + t3) / 2 with an uncertainty of (t3 − t0) / 2).
The analysis reports this separately, with its uncertainty, as a cross-check on L.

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

- Responder phone: model, Android version, OEM skin, app version, all recorded.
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
| Analysis, drift-safe bound, reboot fallback, missing records | `backend/e3/analyse_e3.py` | 22 tests on synthetic records |
| Responder-app receipt capture with boot count, notification, upload worker, duplicate check | `responder/` (0012 Addendum A, 0014, 0016) | JVM tests, Lint, assembles; **never run on a phone** |
| Responder screens: notification permission, sign-in, joining a household | none yet | **not built: awaits Aanya's sketch** |
