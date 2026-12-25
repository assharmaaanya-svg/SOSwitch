# Next implementation milestone, January 2027

Written on 25 December 2026 for Aanya's decision. Nothing here is implemented or approved.

## 1. Where the project is against the roadmap

The architecture's roadmap (Part XVIII, p. 52) puts "phone sensing, fusion, check-in" from
1 January to 21 February, and Checkpoint 2 on 15 February: one staged scenario running end
to end, from the phone to a claimed incident.

| Piece the checkpoint needs | State in the repository | Measured on a phone? |
|---|---|---|
| Protection service that stays alive | `ProtectionService`; 011 passed with lock, exemption and ColorOS switch | yes, 30 min runs; longer runs need decision 0019 |
| IMU features (Part IV.1) | **none**: the service only counts accelerometer callbacks | no |
| M1 fall classifier | none; no data or training yet | no |
| Audio front end, M2 alarm subset, M4 help phrase | none; no `RECORD_AUDIO`, no model | no |
| Fusion engine and verification gate | `detection/`, 232 app tests | software only |
| Saving incident state, recovery, outbox | `incident/`, decision 0017 | emulator only |
| **Connection from sensing to the pipeline** | **missing**: `ProtectedPipeline` has no caller (audit finding F1) | no |
| Check-in screen and spoken prompt | none; needs Aanya's sketch | no |
| Backend incident lifecycle and fan out | `backend/`, emulator tested | no; needs a Firebase project |
| Responder alert screen | none; needs Aanya's sketch | no |

The gap is clear: everything downstream of the evidence exists and is tested, and nothing
upstream produces evidence from a real sensor.

## 2. Proposed milestone: IMU evidence into the pipeline

**Goal:** a real accelerometer impact on the phone, such as a safe object drop onto a
cushion, produces IMU evidence that reaches the fusion engine and the verification gate on
the device, and the session log shows each step. No ML, no audio and no screens yet.

**Why this first.** It closes F1, it is the one sensing pathway the current permissions and
foreground service type already cover (`health` with `ACTIVITY_RECOGNITION`, Part VIII.2),
it needs no model download and no new permission, and it turns the tested downstream code
into something a phone actually drives. It is also what Checkpoint 2's staged fall scenario
needs first.

**Scope, in order:**

1. **`sensing-imu` as a pure Kotlin package** with JVM tests: signal vector magnitude, the
   first-order gravity filter with alpha from the measured sample interval rather than an
   assumed 50 Hz, the candidate gate (illustrative 2.5 g, configurable), and the four
   multiphase features of Part IV.1 (pre-impact minimum, peak and jerk, orientation change
   with a clamped cosine and zero-norm guard, post-impact stillness). Golden test vectors
   computed by hand and by an independent Python reference, as Part VII asks.
2. **A provisional, explicitly uncalibrated rule** turning features into IMPACT and
   IMMOBILITY evidence until M1 exists. The output is labelled as a placeholder score, not a
   log-likelihood ratio, in code and in every record, so nobody mistakes it for M1.
3. **Wiring**: the service feeds samples to `sensing-imu` on its sensor thread and passes
   evidence to `ProtectedPipeline` through one serial dispatcher (Part VIII.3). The 1 Hz
   evaluation tick runs on the same dispatcher. Uploads stay in the outbox, because there is
   no backend project.
4. **A session record of evidence**, in a new local CSV beside the heartbeat file, with no
   raw sensor data: time, feature values, provisional score, fusion score, gate state. Kept
   in `no_backup` and excluded from backup like the rest.
5. **A device protocol** for safe object drops and ordinary handling (picking up, putting
   down, walking with the phone), declared before it runs, reporting how often the gate
   fires on ordinary handling. This is not E7, which needs M1 and a dummy.

**Not in this milestone:** M1 training, audio, check-in UI, responder UI, real alerts.

**Acceptance:** all existing tests still pass; new JVM tests for every feature formula,
including boundary and invalid input; an emulator test of the wiring; and one device session
in which a declared object drop produces IMPACT evidence and a fusion score in the record.

## 3. What can run alongside it

| Work | Blocked on | Can start now? |
|---|---|---|
| Wake lock lease (0019) and the L1 to L4 runs | Aanya's approval of 0019 | yes after approval; runs overnight on the phone |
| Check-in screen and spoken prompt | Aanya's sketch | the non-visual parts, such as the response capture state, can |
| Audio front end and M2 | checking YAMNet's licence, model format and preprocessing from the official source; adding `RECORD_AUDIO` and the `microphone` service type | the research step can; the code waits for the IMU milestone |
| M1 training | dataset licences (SisFall, MobiAct and others, Part VII) | the licence review can |
| Contact alerting and E3 | a Firebase project with billing, a second phone | no |

## 4. Decisions needed from Aanya

1. Approve, change or reject decision 0019 (the wake lock lease).
2. Approve this milestone, or pick another first.
3. A sketch for the check-in screen, so that work can start in parallel.
4. Whether to start the YAMNet and dataset licence review now.
