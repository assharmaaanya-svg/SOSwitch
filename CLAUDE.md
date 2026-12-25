# SOSwitch engineering handover

**Project:** Technovation Girls 2027 Junior | **Developer / product owner:** Aanya (solo)
**Handover:** 12 December 2026, UAE time | **Last documented coding session:** 10 December 2026
**Repository:** private `assharmaaanya-svg/SOSwitch` | **Application ID:** `com.soswitch.app`

You are the implementation partner for SOSwitch. Work directly in the existing repository, not in a new application. Aanya owns the product decisions, learning, experimentation and final submission. ChatGPT has provided research, mathematical explanations, architecture review, incremental implementation guidance and working-log assistance; it remains an independent review and planning partner. Explain your work so Aanya can understand, reproduce and defend it. Do not imply AI-generated code was written independently by her.

## 1. Read these sources before coding

1. **`Unwitnessed Emergency Detection Product and Engineering Architecture (2).pdf`** (present in the repository root), the revised 58-page phone-only architecture. **Verified by content on 12 December 2026** as the correct revised document: decision D3 of 9 December 2026 selects Architecture A (phone only), and Part IX is titled "Hardware (removed)". The handover previously named a `(1)` file, which is not present; identify the document by these contents, not by its filename, and do not use any older PDF that still describes room hardware. Read the entire revised architecture at the start of the handover; revisit the specific sections for every feature. Treat the PDF's reference sketches as untested specifications, not ready-to-run code. Distinguish its facts, recommendations, assumptions, targets, unverified claims and future features.
2. **`DESIGN.md` at the repository root**, the revised Night Sky design rules. This is the canonical copy (decision 0004, 12 December 2026). `app/DESIGN.md` now holds only a pointer to it and must never regain design content. Read the actual current root file before touching UI. It overrides the PDF's older visual styling. Aanya must provide a sketch before any new user-facing screen. Do not invent a layout or choose a final font without her approval.
3. **The actual checked-out repository**, including existing tests, Gradle configuration, manifests, Git history and any development notes. This is the authority on what is actually implemented. This handover is a historical snapshot, not a live code inspection. If code differs from this file, inspect and report the difference before modifying it. Do not overwrite newer work to match this snapshot.

Use architecture as the target, DESIGN.md for presentation, code and reproducible evidence for current reality. If safety or privacy is at issue, or sources conflict, record the conflict and choose no unsafe behavior; obtain Aanya's decision before consequential changes. Ask for missing architecture/design files rather than reconstructing them from guesses. For PDF references, cite Part/section and PDF page, not just the filename. Do not treat competition dates or Android/cloud policy claims in the PDF as independently verified current facts; check official sources before relying on them.

### Architecture map

| Part | Use it for |
|---|---|
| I–III | Problem, target users, feature/validation chain F1–F7, observability limits, software-only scope |
| IV–V (pp. 10–15) | IMU, audio, usage features; M1–M5, calibration, inference budget |
| VI (pp. 15–22) | Evidence, decay, correlation, decision theory, verification, pseudocode, scenarios, robustness, ablations |
| VII | Datasets, ethical data collection, leakage-free splits, reproducibility |
| VIII | Android foreground service, permissions, threading, modules, battery, responder push |
| IX–XII | Hardware removed; escalation, UX and Firebase backend (read current sections, not older hardware plan) |
| XIII–XIV | Privacy, security, failure analysis, experimental metrics and user research |
| XV–XVI | Original contribution, repository structure, module interfaces and reference sketches |
| XVII–XVIII (pp. 49–52) | Feasibility experiment gates and development roadmap |
| Remaining sections | Risks, decisions and source verification; consult as needed |

## 2. Product intent and scope (non-negotiable)

SOSwitch is an Android-first, phone-based system for older people who spend time alone, initially in Abu Dhabi. It notices *possible* emergencies, checks with the person first, alerts their chosen circle if they cannot answer or explicitly request help, then tracks whether somebody actually claims the incident. It is not a diagnosis system or replacement for emergency services. The competition prototype must remain clearly labelled experimental; do not use it for actual protection.

Core pathways: fall/collapse-like motion with corroborating evidence when the phone is carried or near; spoken help within microphone range; audible environmental alarm recognition; prolonged atypical phone inactivity; manual help request. No claim to detect all falls, seizures, stroke, choking, cardiac arrest or fire itself. A phone cannot reliably observe a person who is out of sensing range. Inactivity is a slow safety net, not immediate detection. Home context is a limited proxy, not proof the person is present.

Original contribution to protect (Part XV): correlation-aware fusion; verification before contact alerts; personalisation from OK-labelled evidence and response-time drills; closed-loop response/claim/escalation; honest coverage reporting. The novelty is the testable combination, not claiming that individual filters or classifiers are new.

Do not add cameras, room hardware, watches, background location tracking, automatic emergency-service calls, SMS/call-log permissions, cloud speech recognition, LLM-based emergency classification, or persistent/raw product audio uploads. Retain English-first MVP and Arabic support as specified; Arabic phrase spotting and voice-call fallback may be cut as stretch features if feasibility dictates. Any optional calls must be consenting-contact test calls under the architecture, never automatically to EMS. Never expand scope to distract from the core loop.

## 3. Working environment and Git

- Native Kotlin + Jetpack Compose, Material 3; Gradle wrapper and JUnit local JVM tests. Inspect actual Kotlin/AGP/SDK/dependency versions; don't upgrade just for convenience.
- MacBook Air M1 (2020), 8 GB RAM. Emulator previously caused serious resource problems; use laptop JVM tests first, then physical Android devices. Realme RMX3686 was the USB test device. Do not assume it is currently attached. Do not change device settings, force Doze, deploy apps, or start real notification tests without Aanya's approval.
- Project was at `~/AndroidStudioProjects/SOSwitch`. Use repo-relative paths, not hard-coded personal paths. Known package directory: `app/src/main/java/com/soswitch/app/`; local tests: `app/src/test/java/com/soswitch/app/`. Check actual tree.
- **Verified baseline as of 12 December 2026: commit `115f03b`** ("Add pure-Kotlin detection core and dual-clock service instrumentation"), which committed the whole detection core, all test classes and the dual-clock/wake-lock service changes that were previously uncommitted. Its parent `b2c8188` was the last pushed checkpoint; earlier `e34e047`, `4e18970`, `1549c7b`. **`115f03b` and later commits are local only unless Aanya has pushed them.** Git may have advanced since. Inspect `git status --short`, `git branch --show-current`, `git log -8 --oneline` and local-vs-remote state. Do not expose authenticated remote URLs.
- Preserve uncommitted changes, existing tests, data and results. Never reset hard, force-push, delete branches, rewrite history or discard unrelated edits. Stage only relevant files; commit/push on Aanya's approval. Use small feature branches/commits and clear messages. Solo developer: request her review rather than inventing a second reviewer (PDF team roles assume 4–5 people).
- Keep repository private. A prior credential exposure was noted; revocation is not independently verified. Do not search for, print, reuse, commit or request personal access tokens. Have owner verify revocation separately. No secrets, service-account JSON, signing keys, participant information, raw recordings, home identifiers or personal device logs in Git. Use least-privilege authentication and ignored local config. Do not send private code/data to outside services without permission.

### Standard verification commands (from repo root)

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
# If applicable, run lint and relevant additional module tests.
open app/build/reports/tests/testDebugUnitTest/index.html
```

Backend (added 15 December 2026; decision 0012, `backend/README.md`). Node 22 is a
user-local, checksum-verified install under `~/.local/node`; `env.sh` puts it and
Android Studio's JDK on PATH for one shell only:

```bash
. backend/scripts/env.sh && (cd backend/functions && npm ci && npm test)
python3 -I backend/e3/test_analyse_e3.py
./gradlew :responder:testDebugUnitTest :responder:assembleDebug
./gradlew :app:assembleDebugAndroidTest   # instrumented tests, run on a device or emulator
```

If modules change, update these commands explicitly. Tests belong under `src/test`, not `src/main`. Use real XML/HTML results, not just BUILD SUCCESSFUL, for test-count claims. Up-to-date tasks can reuse results; use `--rerun-tasks` when a fresh baseline is necessary. Preserve original reports outside generated build folders; no overwriting historical evidence. A failed build is a finding, not permission to weaken an assertion. Read the first error, fix root cause, retest.

## 4. Current implementation snapshot: Android infrastructure (9 December)

Expected files/features, verify in checkout:

| Component | Current known implementation |
|---|---|
| `ProtectionService.kt` | Foreground health service, `SensorEventListener`, default accelerometer at `SENSOR_DELAY_GAME` (~50 Hz target); counts callbacks only, does not yet extract motion features. Handler heartbeat every 60 s, separate 1 s diagnostic updates; notification, registration/unregistration, START_NOT_STICKY. |
| `AndroidManifest.xml` | Foreground service/health, ACTIVITY_RECOGNITION, POST_NOTIFICATIONS, WAKE_LOCK for experiment; current microphone support not implemented. Check current platform requirements before adding permissions. |
| `MonitoringState.kt` | StateFlow snapshot for running, sensor registration, uptime, heartbeat count, sample count and estimated Hz. Running/registered is not proof of coverage. |
| `MainActivity.kt` | Temporary Start/Stop and developer readouts; permission requests; not the final protected-person UI. |
| `Color.kt`, `Theme.kt`, `Type.kt` | Initial Night Sky tokens, system light/dark, provisional system font, no dynamic wallpaper colors. Accessibility/unused theme roles not fully verified. |
| CSV logging | Unique `heartbeat-<UUID>.csv` in `noBackupFilesDir`, single IO executor, header and heartbeat rows, normal shutdown. |
| Dual clock experiment | `elapsedRealtime()` (includes sleep) and `uptimeMillis()` (excludes deep sleep); difference measures elapsed time spent asleep. Added `elapsed_ms,awake_ms,sleep_ms` columns. |
| Partial wake-lock experiment | `PowerManager.PARTIAL_WAKE_LOCK`, tag `SOSwitch:Monitoring`, non-reference-counted, acquired with 40-minute timeout and released on destruction. Experimental only, not an always-on solution. Doze/OS restrictions may still interrupt execution. |

Logger schema generations. **Generation 3 added 12 December 2026**; earlier files are untouched and still readable, and each session writes its own UUID-named file so none ever mixes generations.

```text
gen 1 (exp 001-003, 4 cols): timestamp,heartbeat,uptime_seconds,motion_samples
gen 2 (exp 004-006, 7 cols): + elapsed_ms,awake_ms,sleep_ms
gen 3 (self-declaring, 34 cols, FIRST column is schema_version) -- SUPERSEDED, see below
gen 4 (self-declaring, 35 cols, FIRST column is schema_version):
  schema_version,session_id,session_label,app_version,boot_id,
  wall_timestamp,heartbeat,uptime_seconds,
  elapsed_ms,awake_ms,sleep_ms,
  hb_expected_ms,hb_actual_ms,hb_delay_ms,
  lock_requested,lock_held,lock_acquired_at_ms,lock_released_at_ms,
  screen_on,charging,battery_pct,power_save,device_idle,
  ignoring_battery_optimisations,
  requested_delay_mode,requested_delay_us,
  motion_samples,sensor_events,sensor_gap_count,
  sensor_dt_min_ns,sensor_dt_median_ns,sensor_dt_p95_ns,sensor_dt_max_ns,
  sensor_dt_truncated,sensor_out_of_order
plus transitions-<uuid>.csv recording screen/power/saver/Doze changes AS THEY HAPPEN
```

**Why gen 4 exists, after gen 3 lasted one session.** Gen 3's first row on the real
device exposed a defect in gen 3 itself: `requested_delay_us` held
`SensorManager.SENSOR_DELAY_GAME`, whose value is the **mode constant 1**, not a
duration. A column named `_us` holding an enum ordinal misleads anyone who trusts the
name. Gen 4 splits it: **`requested_delay_mode`** holds the constant and
**`requested_delay_us`** the documented period for that mode (GAME = 20000 us). The
version was bumped rather than a v3 column's meaning quietly changed, because a schema
version has to mean a fixed thing. Only one throwaway diagnostic file was ever written
as v3, no experiment, and `tools/analyse_heartbeats.py` knows the quirk. Nothing in the
analyser computes from either column: **the requested rate is a hint, never the achieved
one** -- 006 delivered ~90 Hz against a 50 Hz request -- so the achieved intervals are
the `sensor_dt_*` columns.

**Three distinctions gen 3 keeps and gen 2 could not.** `lock_requested` (the independent variable) is not `lock_held` (what the framework reports back). `lock_held` is not proof Android honoured the lock continuously, so the **dual clock remains the primary outcome**. And **an unavailable measurement is an EMPTY FIELD, never 0 or false** -- `device_idle` empty means "not reported", which differs from "not idle"; a reader treating empty as zero converts "we do not know" into "the answer is no". Analyse with `python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes N`, which reads all three generations and warns on screen-on, on-power, unheld-but-requested locks, unmeasured states, truncated interval buffers, out-of-order timestamps, reboots and premature termination. Preserve backwards readability. Wall timestamp is for records; monotonic time for durations. Never infer uninterrupted sensing from the count or foreground notification alone. Avoid changing monitoring instrumentation until the pending controlled experiment is recovered, or document exactly which code/config produced each result.

### Physical-device evidence: preliminary experiments, NOT formal E1/E3

| Experiment | Recorded evidence / interpretation |
|---|---|
| 001 | Connected phone: later three intervals ~60 s, ~50.7 samples/s; earlier interval 83.181 s; later heartbeat #10 at 1250 s, 27200 callbacks. |
| 002 | Persistent CSV verified; first 120 s ~50 Hz. Later #31 at 1800 s, 105581 callbacks; #32 at 2004 s, 109078; interval 204.683 s, ~17.09 callbacks/s during that interval. |
| 003 | Locked, unplugged baseline, ~46 min as reported, battery 99→98%. Final CSV row #12 at 2687 s, 36002 callbacks; longest logged gap 673.743 s; average ~13.40 callbacks/s, 12 recorded heartbeats vs 45 nominal scheduled through last record (including initial). Relative sample delivery ~26.8% of nominal 50 Hz, NOT coverage or emergency accuracy. |
| 004 | Awake dual-clock check: elapsed 60014 ms, awake 60014 ms, sleep 0, 3197 callbacks (~53.28 Hz). |
| 005 | Locked baseline: last observed row elapsed 775340 ms, awake 120013 ms, sleep 655327 ms, 6328 callbacks. ~84.5% asleep through last logged row, ~52.73 callbacks/s per awake second versus ~8.16 per elapsed second. Longest observed interval ~411.556 s. Reported full duration inconsistent with timestamps; do not claim completed 30 min. |
| 007 / 008 | **RUN 22 December 2026, results in `docs/experiments/007-008-results.md`.** 007 (lock off) was never killed (stopped at 42.9 min) but was about 80% asleep, with 7 of 31 heartbeats inside the planned 30 min and gaps up to 550 s. 008 (lock on) never slept and kept every heartbeat on time, but was **killed by the system at 10.72 min, 5.05 min after the last screen-off**, the same figure as diag-001. Hypothesis from two sessions: ColorOS kills an app holding a partial wake lock about five minutes after screen-off on battery. One pair, not causal. The Amendment A window rule (cut by heartbeat number) breaks when heartbeats stall and needs amending before a repeat. The unretrieved 13 December attempt `15e1f85b` ran lock off for 89 h until the battery died, 11.1% heartbeat coverage, 88.9% asleep. **E1 is not ready.** As prepared on 12 December: Paired wake-lock comparison, control (lock off) and intervention (lock on), **same APK**, arm selected per session. Protocol, declared denominators and deviation log in `docs/experiments/repeat-protocol-007-008.md`. **Declared before any data: planned 30 min per arm, 60 s heartbeat, denominator 31 heartbeats, primary outcome `sleep_ms/elapsed_ms`.** Select the arm by launching the activity with extras, then pressing Start -- there is NO user interface for it, by design: `adb shell am start -n com.soswitch.app/.MainActivity --es session_label exp007-lock_off --ez wake_lock_enabled false`. **With no extras the default is wake lock REQUESTED**, so an unconfigured run reproduces 004-006 rather than silently becoming a control run. Run 007 first. Do not claim causality from a single pair. |
| 009 / 010 | **RUN 23 December 2026, results in `docs/experiments/009-010-results.md`**, reversed order, battery optimisation exemption ON for both, pass and fail criteria declared first (`protocol-009-010.md`). 009 (lock on) **fails C1**: killed at 10.78 min, again **5.05 min after the last screen-off**, so the exemption does not stop the kill (now three lock-on battery sessions killed at 5.05 min, none of four others). 010 (lock off) **fails C2 to C4**: 86% asleep in the window, heartbeat delays up to 491 s, sensor gaps up to 42 s; it survived 28 h. Mechanism identified: `Handler.postDelayed` runs on `uptimeMillis`, which stops during CPU sleep, so the heartbeat counts awake seconds. **E1 still not ready.** |
| 011 / 012 | **RUN 25 December 2026, results in `docs/experiments/011-012-results.md`.** One change from 009/010: ColorOS **"Allow background activity" turned ON** (it had been off for every session 001 to 010; auto launch left off; exemption on). **011 (lock on) PASSES all four criteria**: 31 of 31 heartbeats, worst delay 19 ms, 0.00% asleep, worst sensor gap 30 ms, never killed (stopped at 40.1 min, 26 min past its last screen-off). 012 (lock off) fails C2 to C4, 88% asleep, so the switch removes the kill but not the sleep. Candidate E1 configuration: lock held + exemption + ColorOS background activity. Needs a repeat of 011 and a battery measurement first; the experiment lock has a 40 min timeout. |
| 013 | **RUN 25 December 2026, results in `docs/experiments/013-results.md`.** Direct replication of 011 (lock on, exemption on, ColorOS background activity on). **Passes all four criteria**: 31 of 31 heartbeats, worst delay 58 ms, 0.00% asleep, worst sensor gap 40 ms, never killed (stopped at 52.6 min). **The short troubleshooting phase is closed.** Heartbeat 41 at 40.0 min was the only row without the lock, the experimental 40 min timeout expiring, which decision 0019 replaces with a lease renewed each heartbeat (implemented the same day, not yet run on the phone). |
| diag-001 / diag-002 | **Diagnostics, not experiments**, in `docs/experiments/diagnostics-2026-12.md`. **diag-001** (interrupted: Aanya unplugged at +5.08 min on purpose) kept running unplugged for 13.0 min and was **killed by the system at +13.81 min, 5.05 min after the final screen-off**. So the kill is NOT a fixed 5.1 min from start; "killed ~5 min after screen-off" is a HYPOTHESIS from one session. Sensor delivery roughly doubled with the screen off (median interval ~20 ms to ~10 ms), an association whose cause is unidentified. **Configuration path verified on device 13 December**: control arm received (`lock_requested 0`, `lock_acquired_at_ms` empty), single-use extras (an un-rearmed Start gives `unlabelled`), and re-arming a running instance takes the newest arm in both directions. |
| 006 | **RETRIEVED AND ANALYSED 12 December 2026: INCONCLUSIVE.** File `heartbeat-5f52a463-...csv`, identified by its 19:10:28 GST start and its position 62 s after the APK `lastUpdateTime` of 19:09:26. **It covers 300.0 s of RECORDED OBSERVATIONS against a planned 1800 s (16.7%); whether the service itself ran that long is unknown, as the CSV records no stop event or exit reason -- `dumpsys activity exit-info` is pending reconnection.** Preservation is verified to BYTE-COUNT equality only; **SHA-256 verification is PENDING** (checksums of the preserved copies are in `SHA256SUMS.txt`). **Heartbeat completeness is not sensor coverage**: it establishes that the 60 s handler ran, nothing about event delivery between heartbeats. Within those 5 minutes: 6/6 heartbeats (100%), longest gap 60.002 s, `sleep_ms` exactly 0 throughout, 83.40 callbacks per elapsed second. **This does NOT establish that the wake lock improved reliability.** Three reasons: the run is shorter than the 673.7 s and 411.6 s gaps it was meant to address; its delivery ran at **90.33/91.63/91.65/89.35 Hz** against a ~50 Hz nominal, where 002 held 50.00-50.03 Hz and the control run `cd2206c2` 44 min later held 50.5-54.3 Hz, and a `PARTIAL_WAKE_LOCK` has no mechanism to raise sensor delivery (double registration and cross-instance double counting were both ruled out by code inspection, leaving a higher actual delivery rate whose cause this data CANNOT identify: another sensor client, device-dependent HAL sampling behaviour, or flushed batched delivery are all consistent with it). **Do not infer screen state from sampling frequency** -- an earlier draft did and that inference is retracted; and the schema records no screen, charging or wake-lock state, so "the lock kept the CPU awake" cannot be told from "the device was awake anyway". **Not a negative result either.** Must be repeated with the schema additions in `docs/experiments/006-partial-wake-lock.md` section 7. Full analysis there; raw data under `~/Desktop/SOSwitch-Evidence/2026-12-12-experiment-006-retrieval/`. |
| 002 correction | Measured on retrieval: coverage was **32/34 nominal heartbeats = 94.1%**, not continuous, with a 204.683 s terminal gap during which delivery fell to 17.08 callbacks/s. |
| undocumented | `heartbeat-eecc3727-...csv`, 18:34 GST, 10 rows, legacy 4-column schema, 100% heartbeat coverage over 9 min at 50-76 Hz. Sits between documented 003 and 004; appears to be an undocumented intermediate run. |

**Experiment 006 retrieval is DONE (12 December 2026).** Twelve session CSVs were pulled whole from `no_backup` and byte-verified; the identification method was validated by reproducing the recorded figures for 002, 003, 004 and 005 exactly before being applied to the unknown file. The application was not started, stopped, reinstalled or modified, and no device setting was changed. Retrieval pattern, kept for reuse:

```bash
ADB="$HOME/Library/Android/sdk/platform-tools/adb"
"$ADB" devices
"$ADB" shell run-as com.soswitch.app ls -lt no_backup
# Replace EXACT_FILENAME with the verified Experiment 006 session file.
"$ADB" shell run-as com.soswitch.app cat no_backup/EXACT_FILENAME > "$HOME/Desktop/SOSwitch-experiment-006.csv"
```

Check correct session, actual start/end, lock duration, screen state, battery, charging, reboot/redeploy events, longest gaps and expected vs recorded heartbeats. Use raw CSV, not screenshots alone. If phone unavailable, work on independent core tasks and clearly retain feasibility as pending. Never fabricate battery change or duration. Keep participant data local.

## 5. Current implementation snapshot: pure Kotlin detection core (10 December)

Package `com.soswitch.app.detection` in app module. The architecture eventually wants a separate pure JVM `core-fusion` module; package is an interim arrangement. Do not restructure the whole project before a baseline test. No actual sensor models or alerts currently connected to this core.

| File | Known responsibilities / APIs |
|---|---|
| `Evidence.kt` | `Evidence(source, group, timestampMs, logLikelihoodRatio)`; IMPACT, IMMOBILITY, VOICE, ALARM, ROUTINE, RESPONSE. ROUTINE is provisional extra group, not in original five. |
| `EvidenceDecay.kt` | `calculate(initialEvidence, elapsedSeconds, timeConstantSeconds)` = exponential decay; finite/positive validation. |
| `FusionConfig.kt` | `GroupConfig(timeConstantSeconds, correlationDiscount)` and `forGroup(group)`; fixed provisional parameters below. |
| `FusionEngine.kt` | `calculateScore(evidence, currentTimeMs)`; validates values, deduplicates latest group/source, decays, discounts positives, sums negatives. Optimised to single-pass max/additional sum; no sorting for aggregation. |
| `DecisionEngine.kt` | `DecisionConfig` and `evaluate(score, config)`; CONTINUE_MONITORING, OBSERVE_MORE_CLOSELY, INITIATE_CHECK_IN. **Unified 12 December 2026 (decision 0003): defaults are 2.0/2.5 everywhere, and `DetectionController` now uses those defaults instead of restating them.** Previously the standalone default was 2/5 while the controller passed 2/2.5, so identical evidence gave different decisions depending on the caller. 2.5 is the illustrative Part VI.5 value and is explicitly uncalibrated. |
| `EmergencyState.kt` | 8 states, 12 events, `EmergencySnapshot(state, enteredAtMs, deadlineMs, reason)`. |
| `VerificationGate.kt` | `transition(current, event, nowMs, config, reason)`; check-in and cancel-window transitions; `VerificationConfig(30000,10000)` ms by default. Timeout precedence added and tested. Other states mostly not implemented. |
| `ResponseTimeCalibration.kt` | `percentile(values, probability)` and `calculateCheckInDuration(responseTimesSeconds)`; min 5 trials, P95 interpolation, 30 s floor, 1.5 multiplier, ceiling to ms; not connected to controller yet. |
| `DetectionController.kt` | `addEvidence`, `evaluate`, `handleEvent`, `evaluateAlarmPattern`; returns `DetectionResult(timestampMs,evidenceScore,decision,emergency,activeEvidenceCount)`; mutable latest-evidence map, monotonic evaluation guard, group-specific expiry, clear evidence on return to monitoring. |
| `AlarmPatternDetector.kt` | `isPatternDetected(beepTimesMs, nowMs)`: distinct timestamps in inclusive 10 s window, at least 3 beeps. Synthetic input only. |
| `RoutineModel.kt` | Present and compiling, **but M5 is NOT complete and v1 is superseded.** 168 hour bins, `RoutineObservation`, `RoutineConfig`, `RoutineStatus`, `RoutineResult`, `calculateHourOfWeek(dayOfWeek,hourOfDay)`, `evaluate(...)`. It has **no callers** (grep returns only `EvidenceGroup.ROUTINE` and its `FusionConfig` entry) and no persistence. Decision 0001 records its data contract as statistically inadequate: `RoutineObservation` has no day identity, so 100 readings from one episode count as 100 observations. Covered by targeted characterisation tests only (16, split stable/inadequate). **Replacement specified in `docs/specs/m5-routine-model-v2.md` (revision 3). Direction APPROVED 12 December 2026 for future SHADOW-MODE implementation; AUTOMATIC ARMING IS NOT APPROVED (decision 0010), and no extensive M5 implementation is to begin at this stage.** Approved already and binding: M5 is an **override only**, never fusion evidence, and `EvidenceGroup.ROUTINE` plus its invented tau/kappa are to be removed when v2 lands (decision 0008, which audits every reference -- note `FusionEquivalenceTest.kt:75` uses `EvidenceGroup.values()`, so removal shifts the seeded random stream and the archived max-error figure); indexing uses a configured **home time zone** with monotonic durations (0007); Part B characterisation tests must be **replaced by v2 regression tests, never left failing** (0009). |

### Mathematical contract (Parts V–VI)

- True LLR: `lambda = ln(P(x|emergency)/P(x|normal))`. From calibrated posterior `p` with calibration prevalence `pi`: `lambda = logit(p) - logit(pi)`. Fit calibration only on held-out development/calibration data, not frozen test. Current numbers are synthetic likelihood-inspired scores, not true calibrated probabilities. Do not apply emergency prevalence twice. Correlation/decay heuristics invalidate exact Bayesian and Wald error guarantees.
- Decay: `l(t) = lambda * exp(-(t - te)/tauG)` with seconds consistent with tau. At `5*tauG`, fraction `exp(-5) = 0.006737947`. Current controller discards at age >= group-specific `5*tauG`; PDF reference sketch uses global max horizon. This is a documented deviation. Expiry of negative evidence may cause threshold crossing; do not ignore it.
- Per group: largest positive decayed value + `kappaG * sum(other positive values)` + all negative values. Sum group scores. `0<=kappa<=1`. A single-pass accumulator tracks strongest positive, other positive sum and negative sum (when new max found, previous max enters additional sum). Expected O(k) with ordinary hash-map grouping, O(k) space. Do not claim measured speedup or battery reduction. Positive aggregation lies between max and sum. Negative dependence and cross-group correlation are unresolved.

| Group | tau (seconds) | kappa |
|---|---:|---:|
| IMPACT | 120 | 0.30 |
| IMMOBILITY | 60 | 0.30 |
| VOICE | 120 | 0.20 |
| ALARM | 90 | 0.20 |
| ROUTINE | 300 | 0.30 |
| RESPONSE | 60 | 0.30 |

All parameters are provisional; only some match illustrative PDF values. Estimate kappa on development data from joint evidence vs individual evidence (VI.6). Avoid double-counting routine inactivity with post-impact immobility. Latest-by-source dedup is not event dedup; equal-timestamp ties, late data, stale data after clearing and repeated real events need review. Bound source IDs and numerical magnitudes; protect against overflow and invalid data. No arbitrary retuning without experiments.

- `theta_observe=2` is an extra prototype decision label, not the architecture's second (contact-alert) threshold. **Reconciled 12 December 2026 (decision 0003): `theta_check=2.5` everywhere**, the illustrative PDF value, configurable per instance and explicitly uncalibrated. `DecisionEngineTest` pins the defaults and asserts standalone/controller agreement so the drift cannot return. Cost ordering `C_falseCheckin << C_falseAlert << C_miss`; select check-in threshold on validation sensitivity/false-check-in burden. Contact-alert decision requires verification, not a higher numeric score alone.
- Percentile interpolation: sort n values, `h=p*(n-1)`, `i=floor(h)`, `j=ceil(h)`, `q=x[i]+(h-i)*(x[j]-x[i])`. Note the weights, zero-based: at n=100, p=0.99 this is `h=98.01`, giving `q = 0.99*x[98] + 0.01*x[99]`, i.e. **0.99 x second-largest + 0.01 x maximum** -- dominated by the second-largest, not the maximum. The estimate is a convex combination of two sample values, so it can never exceed the sample maximum.
- **Tail resolution, CORRECTED 12 December 2026 (decision 0010 correction A).** Three quantities must be kept apart: the ECDF step size `1/n`; the **marginal predictive** probability `P(X_new > sample max) = 1/(n+1)`, which is averaged over samples and is NOT a conditional guarantee for the sample you hold; and the distribution-free tolerance `P(F(max) >= 0.99) = 1 - 0.99^n`. The last is what bears on arming a safety pathway, and it is demanding: **299 independent observations** are needed for the sample maximum to cover 99% of the population with 95% confidence, and **at n=13 that confidence is 12.25%**. `1/(n+1)` is NOT an information-theoretic resolution limit; do not describe it as one. Never quote a probability from a threshold built on a quarter of data. See `docs/specs/m5-routine-model-v2.md` section 6.4.
- **Why heavy tails fail (identified 12 December 2026).** A MAD-based scale estimator measures the CORE, not the tail. MAD-implied sigma at unit variance: normal 0.999, Student-t(3) 0.654, Laplace 0.725, bimodal 0.648, bounded uniform 1.285. So the threshold is set too low for heavy-tailed laws and too high for light ones, by construction. This is the single mechanism behind the misspecification results and the floor-binding cases, and it is why no probability may be attached to the output.
- **Five quantities that must never be conflated** (same spec, section 7): hourly exceedance probability; probability of initiating a check-in; check-ins per person per week; false external contact alerts; detection sensitivity. If all 168 hourly categories each had a 1% exceedance probability, the expected number of exceeding categories would be **1.68 per week** -- and expectation is linear, so that holds whatever the dependence between hours. Check-in time `max(30,1.5*P95)` seconds; example sorted `[8,9,11,12,14,15,16,18,22,30]` gives P95=26.4, duration=39.6 s. **Verified 12 December 2026: the exact result is 39600 ms**, since `1.5 x 26.399999999999999 = 39.59999999999999` and `ceil(39599.99999...) = 39600`. The existing test asserts the range `39600..39601`, which passes but hides the exact value. Min 5 trials is provisional and statistically weak. Address nonresponse, repeated trials, actual captured timestamp and appropriate upper bound with user research.
- Architecture worked fall example: at t=0, impact 2 and sound 1.5 → `2+0.3*1.5=2.45` (no check-in). At t=45 s, stillness 1.2 and no-use 0.2 → `2.45*exp(-45/120)+1.26=2.9438587328...`, check-in. No response until t=75 → ALERTING (software only). OK at t=50 → monitoring and clear. Ordinary addition 3.5 would prompt at t=0; this is a synthetic trade-off demonstration, not proof of fewer false alarms. Dropped phone: 2 at t=0, unlock -3 at t=4 → `2*exp(-4/120)-3≈-1.065568`, remain monitoring.

### Verification and temporal contract (VI.3–VI.4)

States: MONITORING, CHECK_IN, CANCEL_WINDOW, ALERTING, ACKNOWLEDGED, RESOLVED, DEGRADED, PAUSED. Events: CHECK_IN_REQUIRED, EXPLICIT_HELP, USER_OK, USER_HELP, USER_CANCEL, DEADLINE_REACHED, RESPONDER_ACKNOWLEDGED, RESPONDER_RELEASED, INCIDENT_RESOLVED, COVERAGE_LOST, USER_PAUSE, RESUME.

- Invariant: no MONITORING → ALERTING without CHECK_IN or CANCEL_WINDOW. Evidence/alarms/routine trigger check-in; explicit help from monitoring or check-in uses cancel window; USER_HELP during check-in can request alert. Accepted OK returns to monitoring, log snapshot as labelled personal negative then clear evidence (currently clear only). Accepted cancel returns to monitoring, log cancellation. Repeated check-in requests must not extend deadline. Score decaying below threshold does not cancel active check-in.
- Current deadline policy: half-open response window `[entry, deadline)`; process timeout first at/after deadline even if OK/cancel is processed first. This is an explicitly provisional decision; PDF pseudocode lists response before timeout, so do not represent it as exact PDF policy. Regression tests cover same processing timestamps, not concurrency. Need captured-event times, window/incident IDs, serial processing, delayed OK/cancel handling and update/withdrawal semantics before real alerts. Do not silently discard genuine user responses or send misleading alerts. Prevent repeated explicit help from indefinitely postponing an existing deadline.
- `ALERTING` is an internal software state only, not evidence an external alert was delivered. Complete responder claim/release/ETA expiry, resolution, pause/auto-resume and degraded handling. Separate coverage status from incident workflow as needed so network/sensor loss cannot erase an unresolved incident. Do not conflate coverage loss with a medical incident; watchdog reports offline status separately. Review architecture state diagrams/tables and record any extension.
- Need injectable clock, actual serial event loop, 1 Hz evaluation plus on new evidence, persist state/deadline/evidence snapshot on every transition, recover same-boot deadlines after process death, handle reboot clock reset safely, reprompt, durable idempotent outbox/retries and no repeated alerts. No unsynchronised calls from sensor/audio/UI threads. Current controller is stateful pure-Kotlin code, not yet strictly pure function of inputs.

### Alarm and routine pathways (latest work)

Alarm: original example 3+ repeated *recognised alarm* beeps in 10 s, independent of fusion threshold. Current inclusive `[now-10000, now]`, unique exact timestamps. Controller watermark `lastConsumedAlarmBeepMs=-1`: filter newer timestamps, consume through latest qualifying beep, trigger check-in only while monitoring; reason `Repeated alarm sound detected`. Same beeps do not retrigger, but a continuous alarm can generate a new check-in; predictions for one physical beep may be counted multiple times; delayed beeps and process death are unresolved. Need validated physical onset/segmentation and bounded storage. Existing `decision` return may say CONTINUE_MONITORING despite alarm CHECK_IN; expose reason/actual action clearly rather than misrepresenting the fusion label. No smoke sensor claim.

M5 routine: `h=(day-1)*24+hour` with Monday=1, Sunday=7; index 0..167. For history at current bin, calculate interpolated P99. Current gap is `min(minutesSinceMotion, minutesSincePhoneUse)`; threshold `max(P99, absoluteFloorMinutes)`; check-in only if gap strictly exceeds threshold, home context true and valid continuous coverage, enough history. Default requested min 100 samples/bin, floor 60 minutes, P99=0.99. These are implementation choices, not validated. Statuses INSUFFICIENT_HISTORY, CONTEXT_UNAVAILABLE, NORMAL_ACTIVITY, UNUSUAL_INACTIVITY. PDF example Tuesday 10:00 (bin 34), P99=95 min, gap=130 min, at home/unused/unmoved → check-in; away → no check-in. Unknown home, lost coverage, missing activity anchors or bad history must not imply safety or count as inactivity. No actual M5 learning, scheduling or persistence yet. Design fixed observation cadence, valid coverage intervals, sleep/time-zone handling, censoring, independent days vs correlated samples, bounded local history, contamination prevention and cold-start policy. Do not count 100 adjacent minute readings as 100 independent days or claim calibrated 1% false alarm probability. **Routine privacy is RESOLVED (decision 0005, approved 12 December 2026): personal routine history and every derived personal distribution stay on-device and are never transmitted.** **Enforced 12 December 2026:** `backup_rules.xml` and `data_extraction_rules.xml` had been left at Android Studio's commented-out template defaults with `allowBackup="true"`, so a future routine database would have been copied to Google Drive. Both now exclude the `database`, `file` and `external` domains from cloud backup AND device transfer. Diagnostic exports are covered by the same rule. Do not relax without a new decision record. The Part XIII privacy inventory ("Leaves the device? No") overrides the Part V M5 table's "synced to backend". Build no backend collection for it. An incident summary may state the reason for a check-in in words, never the histogram, distribution or threshold.

## 6. Verified software evidence and test baseline

**Baseline after the laptop milestone of 25 December 2026, MEASURED at `26899ee`** with
`--rerun-tasks`: Android app **339**, responder 19, backend unit 13, emulator **73**, end to end
2, Python X1 11, heartbeat analyser 9, E3 analysis 22. All passing, 0 skipped, the app's source
`@Test` count matching the XML. Evidence: `~/Desktop/SOSwitch-Evidence/2026-12-25-laptop-milestone/`.
Synthetic and simulated only.

**Baseline after the failure mode audit, MEASURED 15 December 2026** (decision 0018 and
`docs/audit/2026-12-15-failure-mode-audit.md`): Android app **232**, responder **19**,
backend unit 13, emulator **71**, end to end 2, E3 analysis 22, all passing with
`--rerun-tasks` and 0 skipped. **Android emulator only:** 7 instrumented tests (Room, the
keystore, recovery across a database reopen) passed on a headless Pixel_8 AVD, API 37, run
with `adb shell am instrument` after `./gradlew --stop` to save memory. Evidence:
`~/Desktop/SOSwitch-Evidence/2026-12-15-failure-audit/`. Physical device checklist:
`docs/experiments/physical-device-checklist.md`; helper `tools/device/session.sh`.

**Baseline after the persistence milestone, MEASURED 15 December 2026** (decisions 0013
to 0017): Android app **230** (192 plus 38 incident persistence tests), responder 14,
backend unit 13, emulator 67, end to end 2, E3 analysis 22. All passing, 0 skipped, run with
`--rerun-tasks`, the app's source `@Test` count matching the XML. Evidence:
`~/Desktop/SOSwitch-Evidence/2026-12-15-persistence/`. Simulated clocks, storage and backend
only: nothing in this milestone has run on a phone.

**Backend baseline, MEASURED 15 December 2026** (decision 0012): unit 13, emulator 53
(rules 9, households 12, incidents 21, coverage and E3 11), end-to-end 2, E3 analysis 11
-- all passing, 0 skipped, source counts matching. Android unchanged at **192**, re-run
with `--rerun-tasks`. Evidence: `~/Desktop/SOSwitch-Evidence/2026-12-15-backend-foundation/`.
These are software tests on synthetic data: they establish nothing about real push
delivery, Doze or detection. **E3 is NOT done**: it needs a real Firebase project
(Aanya's billing decision, 0012 §6), the responder app, and a second physical phone.

**MEASURED 12 December 2026 after schema v4: 192 tests, 0 failures, 0 errors, 0 skipped** (189 at the instrumentation milestone, plus 3 for the v4 delay-mode split). Earlier figure: **189 tests, 0 failures, 0 errors, 0 skipped**, `:app:assembleDebug` succeeding (app-debug.apk 11,774,136 bytes). Source `@Test` count 189 matches the XML. The **143-test baseline is preserved intact** -- every earlier class retains its exact count, verified class by class -- and the 46 added are `HeartbeatSchemaTest` (23), `SampleIntervalTest` (19) and `ExperimentConfigTest` (4). The detection engine, M5, fusion parameters and verification gate were NOT touched in this milestone.

The latest actual Gradle screenshot (10 Dec, 11:35 GST) establishes **89 passed, 0 failures, 0 skipped, 1.208 s reported duration**, 88 custom tests and one default example test. Earlier screenshot (11:12 GST) establishes 75 passed (74 custom), zero failed/skipped, 0.623 s. The newer screenshot includes timeout correction and optimisation. Raw stdout for the equivalence suite was supplied by Aanya.

| Test class | Count at verified 89-test milestone |
|---|---:|
| EvidenceDecayTest | 7 |
| FusionEngineTest | 8 |
| DecisionEngineTest | 13 |
| ArchitectureScenarioTest | 3 |
| VerificationGateTest | 15 |
| ResponseTimeCalibrationTest | 15 |
| DetectionControllerTest | 13 |
| DeadlineRegressionTest | 10 |
| FusionEquivalenceTest | 4 |
| ExampleUnitTest | 1 |

Equivalence suite (0.447 s in report): 10,000 seeded random comparisons against original sorted reference (seed 20261210), 1,000 positive bounds (seed 42), 1,000 permutation checks (seed 123), 1 equal-value edge case = 12,001 generated cases inside four JUnit tests, NOT 12,001 separate tests. Tolerance `1e-6`; actual max absolute error `1.4210854715202004E-14` (~70.4 million times below tolerance). This tests numerical equivalence on synthetic bounded inputs, not model accuracy, all floating-point values, repeated timestamp ties or speedup.

**MEASURED BASELINE, 12 December 2026** (read from JUnit XML, not from BUILD SUCCESSFUL):

- At commit `115f03b`, before that day's changes: **117 tests, 0 failures, 0 errors, 0 skipped**, per-class times summing to 1.432 s. This confirmed alarm integration complete and retired the earlier "expected total 117" as measured fact.
- After that day's changes: **143 tests, 0 failures, 0 errors, 0 skipped**, per-class times summing to 0.863 s. The 26 added tests are `RoutineModelCharacterisationTest` (16), `AlarmSegmentationCharacterisationTest` (5), `NegativeEvidenceCorrelationTest` (3) and 2 added to `DecisionEngineTest`. `:app:assembleDebug` also succeeds.
- `@Test` methods counted in source match the XML in both runs, so no test is silently disabled.
- Evidence archived outside `build/` under `~/Desktop/SOSwitch-Evidence/`, each run with a `PROVENANCE.txt` naming commit, command, toolchain and dirty-tree status.

The three new suites are **characterisation** tests: they pin current behaviour, including behaviour known to be wrong, so that a deliberate redesign breaks them loudly. `RoutineModelCharacterisationTest` Part B is **expected to fail** once the M5 v2 contract lands; that failure is the signal the redesign took effect. Do not weaken those assertions to make them pass.

Do not assume completion merely because Aanya said 'next'. Check the live repository and report fresh totals. Past bugs: duplicate Kotlin declarations/imports in FusionEngineTest; VerificationGateTest accidentally in src/main (JUnit unavailable), resolved by moving to src/test. Preserve the fixes.

Use existing test classes; don't duplicate or delete them. Add tests for boundary conditions, invalid inputs, monotonic time, stale events, invariants and replay. Keep random seeds and reference implementation independent. Test real integration separately from synthetic cases; never present test pass rate as emergency detection accuracy. Archive actual XML/HTML/screenshot and commit hash for each major milestone; raw reports may be in `~/Desktop/SOSwitch-Evidence/` but copy completion was not verified.

## 7. Next tasks (first handover session)

Do not implement the whole roadmap at once. First inspect the repository, read both specifications, and run a fresh baseline. Give Aanya a concise audit: current branch and safe commit ID, uncommitted changes, files actually present, test totals/failures, architecture deviations, and blockers. Preserve any newer work. Establish whether RoutineModel is present and which alarm tests are complete. Do not report guesses as results.

Then propose the smallest next change. If the code matches the snapshot and owner wants to continue current laptop-only work:

1. **DONE 12 December 2026, differently from as written.** Alarm integration verified complete (13 + 15 tests passing). An exhaustive `RoutineModelTest` was deliberately **not** written: decision 0001 records that it would have locked in a data contract that cannot express what F5 asks for. Targeted characterisation tests were written instead, and the replacement is specified in `docs/specs/m5-routine-model-v2.md`. **Next step on M5 is Aanya's approval of that specification**, then implementation of the v2 contract, then the full suite against v2. Reproducing the PDF Tuesday example (bin 34, P99 95 min, gap 130 min) is already done and passing, from labelled synthetic history.
2. Integrate prequalified inactivity into controller via verification gate only; design duplicate/rearm behavior for a single continuous inactivity episode, no active deadline extension, respect coverage/unknown context. Add integration tests, preserve reasons and avoid mixing inactivity override with duplicate routine LLR. Do not fabricate actual history. Document decisions before integrating.
3. Wire personalised countdown config from existing calculator, test actual deadline derivation. Design and test event capture/processing, state persistence/recovery, serial event loop, coverage/incident separation and user responses. Keep external alerts disabled until safe test-mode integration. Work in small reviewed steps.
4. Establish reproducible test evidence, decision records and a Git checkpoint with Aanya's approval. Do not commit as if tests ran if they did not. If actual phone available, prioritise Experiment 006 retrieval and E1/E3 infrastructure even before further core refinements.

**Status 15 December 2026:** with the Realme unavailable, 007/008 stay PENDING exactly as
prepared (session `15e1f85b` started 13 December; on reconnection save `dumpsys activity
exit-info` FIRST). Priority (4), E3 infrastructure, was advanced on the laptop: backend
foundation, incident lifecycle and E3 harness are built and tested in the emulators
(0012). Responder app `:responder` added without screens (0012 Addendum A; 9 tests;
Firebase BoM pinned to 34.19.0 because 35.x needs Kotlin 2.4). Not yet built: responder
screens (need Aanya's sketch).

**Status later on 15 December 2026.** Comments rewritten to the standards in section 9
(05edab0). Medical notes removed from the backend (0013). A retried fan out no longer
re-alerts people already reached, and the responder drops duplicate copies (0014). A
duplicated ETA task no longer re-alerts the circle, and two lifecycle changes are
**proposed in 0015 and await Aanya's decision** (takeover after an ETA expires, and what a
report more than 120 s into an open incident should do). The E3 bound is derived with clock
drift and three analysis defects are fixed (0016). A deployment guide with the Doha region
check is in `docs/deployment/` (nothing deployed, billing still postponed). The protected
phone now saves its verification state, recovers after process death and reboot, and
uploads alerts through a durable signed outbox (0017, package
`com.soswitch.app.incident`). **The reboot rule in 0017 section 3 awaits Aanya's review.** The failure mode audit
of the same day recommends decisions for 0013, 0015 and 0017 (section 4, none implemented)
and confirms one unsafe behaviour, F5: a phone that loses its incident counter while keeping
its device id has its next emergency swallowed as a duplicate of an old incident. The
proposed fix is to store identity and counter together and never enable destructive Room
migration. **On reconnecting the Realme, follow section 0 of the checklist and do not
reinstall the app before 007 and 008 are finished.**

**Status 22 December 2026.** 007 and 008 were run and analysed (see the table in section 4
and `docs/experiments/007-008-results.md`). Neither configuration approaches E1's 99%
heartbeat coverage. The next step is Aanya's choice of what to test next: a battery
optimisation exemption for both arms, ColorOS background permissions, or a wake-up alarm
heartbeat in place of the handler. A reversed-order repeat pair is still needed. Keep the
current APK installed until that decision, so a repeat uses the same build.

**Status 24 December 2026.** 009 and 010 ran with the exemption on (see
`docs/experiments/009-010-results.md`). The exemption stops neither failure. The analysis
window is now cut on elapsed time (`7fd6521`, tested in `tools/test_analyse_heartbeats.py`,
run with `python3 -I tools/test_analyse_heartbeats.py`). Remaining options, Aanya's choice:
ColorOS background and auto-launch permissions, or an `ELAPSED_REALTIME_WAKEUP` alarm
heartbeat, which needs a decision record. The exemption is still on and is now part of the
phone's recorded state.

**Status 25 December 2026.** 011 and 012 ran with ColorOS background activity allowed
(`docs/experiments/011-012-results.md`). 011 is the first lock-on session to survive on
battery with the screen off and it passed every criterion. Next, Aanya's choice: repeat 011,
then measure battery over a longer lock-on run. Both the exemption and the ColorOS switch are
now on and part of the phone's recorded state; auto launch is still off.
No real transport exists until a Firebase project does, so uploads wait in the outbox.

**Status 25 December 2026, later.** 013 replicated 011 and closed the short phase. Decision
0019 (wake lock lease, two locks handing over each heartbeat, 180 s lease) is approved with
safeguards and implemented with 19 tests; the monitoring status now separates heartbeat,
sensor delivery and detection, which is not connected, and the notification shows it. The
new APK is NOT installed: installing it is the first step of stage L1 (2 h). The IMU feature
core (`249e5c4`, `docs/specs/imu-features-v1.md`) is a preliminary engineering baseline;
**Claude Chat owns the mathematical specification and its revision**, and the Kotlin is changed
only to an approved revision, verified against approved reference fixtures. Placeholder IMU
scores must never drive live decisions or alerts. X1 raw recording is planned in
`docs/plans/x1-accelerometer-recording.md`, not built. Licence status is in
`docs/plans/licence-review-2026-12.md`.

**Status 25 December 2026, laptop session (Realme away).** The L1 smoke test is PAUSED part
way (session `27714758`, four heartbeats on time, Stop not yet pressed; record in
`docs/experiments/protocol-L1.md`). **The installed APK is `10d57ad` and the code has moved on:
do not reinstall before L1 has run on that build.** On reconnection: retrieve the smoke
session's files and exit-info first, have Aanya press Stop, check `session_stop` and
`lock_released`, then run L1. Built on the laptop since: the X1 raw recorder and
`tools/analyse_x1.py` (off by default, needs a newer APK, pilot only after L1); the IMU
reconciliation with Claude Chat's proposal (`docs/specs/imu-proposal-reconciliation.md`, its
material preserved under `docs/research/imu-proposal-claude-chat/`) and a fix for non finite
samples in the 249e5c4 baseline; `ImuEvidenceGate`, which sends every placeholder score to a
shadow sink and admits nothing live; the YAMNet framing and log mel front end checked against an
independent reference; `checkin/` (personalised duration and a countdown state for the future
screen); `SimulatedEscalation` for demo mode; and the signed watchdog heartbeat, not yet called
by the service. What real alerting still needs is in `docs/audit/2026-12-25-alerting-gaps.md`.

**Priorities as at 12 December 2026 (decision 0010), in order: (1) retrieve and analyse Experiment 006 from the Realme device; (2) establish whether the partial wake lock meaningfully improved background monitoring coverage; (3) prepare the formal E1 background reliability experiment; (4) establish E3 notification-delivery infrastructure; (5) begin privacy-preserving routine data collection once monitoring reliability permits.** No further large M5 research cycle. December's main gates are phone feasibility (E1) and push reliability (E3), not endlessly adding synthetic tests. Laptop-only mathematical work was advanced because phone was unavailable. Avoid gold-plating or speculative features. If owner wants a broader implementation batch, give explicit file plan/acceptance tests, finish one coherent milestone, stop for review rather than unbounded autonomous work.

## 8. Remaining architecture roadmap

### Physical sensing and intelligence

Follow Parts IV–V and VIII; no ML has been trained or integrated as of documented snapshot.

| Model | Target implementation |
|---|---|
| M1 | ~50 Hz accelerometer/gyro features on candidate six-second windows; gradient-boosted trees first, small 1D CNN only if justified. Distinguish device falls/ADL from human falls. |
| M2 | Frozen YAMNet, only relevant sound classes, energy gate; confirm model format/license and preprocessing from official source. |
| M3 | Train small logistic/MLP impact-sound head on 1024-d YAMNet embeddings; safe recorded impacts vs household noise. |
| M4 | Lightweight frozen speech embedding + custom help-phrase classifier, openWakeWord-style; English first, Arabic only with measured reliability, distinguish high confidence explicit help vs weak evidence. |
| M5 | Empirical hourly routine model (not ML), personal P99 + floor and home/coverage safeguards. |

IMU reference: SVM `sqrt(ax^2+ay^2+az^2)`; gravity low-pass `g[n]=alpha*g[n-1]+(1-alpha)*a[n]`, `alpha=tau/(tau+dt)` (~0.98 at 50 Hz with tau 1 s). Use actual sensor timestamps/gap checks, not assumed constant sampling under sleep. Pre-impact min, peak, jerk `abs(delta SVM)/dt`, pre/post gravity angle with clamped cosine and zero-norm guard, post-impact stillness std. Candidate gate ~2.5g illustrative. No unsafe human fall simulations; use dummy/object drops, safe ADL and supervised consented protocols. Audio: 16 kHz mono, YAMNet-compatible 25 ms Hann/10 ms hop, 64 log-mel bands, 0.96 s patches; adaptive quiet-only RMS noise floor, spectral flux and coincidence ±1 s with IMU. Verify preprocessing against real model. Raw audio and raw IMU in bounded RAM in product, not uploaded. Record consented research samples only under approved separate protocol, with explicit retention/deletion.

Calibration and data: read VII in full. Verify dataset access/license (SisFall, MobiAct, UP-Fall etc.; waist-worn vs phone domain shift). Group splits by person, audio by household/session, before augmentation; normalisation from training only; calibration separate; frozen held-out test touched once after parameter freeze, recorded git tag. Real held-out speakers not synthetic TTS voices. Save code commit, seed, data manifest hash, preprocessing/calibration params, model version and actual results. Platt scaling (or isotonic if sufficient data), reliability diagrams, Brier score and prior correction to LLR. Train/serve golden feature-vector parity. Don't claim model performance without data; no synthetic metrics presented as actual.

### Android, backend, responder

- Architecture modules: core-fusion (serial pure Kotlin), sensing-imu (HandlerThread), sensing-audio (dedicated capture and bounded model worker), checkin (voice/TTS + UI/notification), data (Room IO, 72 h rolling evidence log, snapshots and local routine stats), net (Firebase, WorkManager retry), protected app and responder app; backend TypeScript Functions, ML scripts, eval/replay, docs. Migrate incrementally after baseline rather than recreating repo.
- Add foreground `microphone|health` types and correct current runtime permissions only as needed. Start mic foreground service from visible eligible screen. Reboot: truthful tap-to-resume, watchdog detects gap. Do not assume a wake lock defeats Doze. Measure service survival, sensor delivery, notification permissions and battery separately; show partial/offline state accurately.
- Follow Parts X–XIII for exact incident/tier/claim behavior. Firebase Auth, household membership/role-scoped Firestore rules, high-priority user-visible FCM, server-owned escalation and server timestamps. Idempotent incident ID from stable device ID + local incident sequence; transaction create/merge (~120 s illustrative window) with dedup and one fan-out; durable retry; delivery/seen/claimed distinct; release/ETA → re-escalate; resolved outcome recorded; only announce a responder is coming after real claim. Watchdog heartbeat each 60 s, silent gap (~5 min illustrative), hysteresis/once-per-episode; offline and back-online status. Test auth/rules, concurrency, duplicate uploads, retries, offline/reboot with Firebase emulators/test accounts; no production billing, deployment, real pushes or phone calls without approval. Separate demo mode from real alerts.
- UI strict DESIGN.md. Night Sky roles only, one main action, no decorative cards/pills/gradients/glows/stat panels; 18 sp body, 28 sp headline, 56 dp main buttons, 12 dp corners, system light/dark, 200% font scaling, accessible contrast, RTL Arabic. Signature switch, hold-to-help (2 s design spec), clear spoken check-in, responder names only when grounded. Font remains provisional system default. Diagnostics eventually Settings → Developer only. Temporary diagnostics are not a final user screen. Ask for sketches, test with older adults, use no fabricated people/status in live UI (design demo examples must be clearly demo).

### Feasibility gates and evaluation (Parts XIV, XVII–XVIII)

These are architecture TARGETS, not achieved results.

| ID | Required experiment / target |
|---|---|
| E1 | 72 h service test across 3 brands, include reboot/battery saver; ≥99% heartbeat coverage after onboarding and watchdog notices gaps. Jan 15 checkpoint at least 2 supported brands; narrow supported devices if fails. |
| E2 | 3×24 h battery/CPU measurements with/without audio gate; ≤8%/day total target. |
| E3 | 50 high-priority user-visible FCM deliveries to test responder in Doze; median ≤5 s, P90 ≤15 s, zero lost. |
| E5 | Help phrases 1–4 m and through door; ≥90% open-room at ≤3 m, ≤1 false accept/24 h household audio target; downgrade unreliable phrases to check-in. |
| E6 | Real test-button/recorded alarm playback, 2/5/8 m, TV on/off, safe volume; ≥95% of 10 s alarm episodes at ≤5 m, no TV false positives in 24 h. |
| E7 | M1 domain shift: false IMU impact evidence ≤5/day on ADL D1, dummy D2 ≥90% detected. |
| E8 | Optional consenting-contact telephony fallback test, ≥95% connections target; no automatic EMS. |
| E9 | 30 staged demo-mode scenarios, median onset-to-alert ≤Tc+20 s, all claimed or last tier. |

E4/E4b removed with hardware. Preliminary experiments 001–006 are not E1/E2 completion. Formal validation: replay same event streams, compare single sensor, naive addition kappa=1, no gate, full system (no-gate offline only, never send real alerts). Report sensitivity with Wilson 95% intervals, false contact alerts per 30 days, false check-ins per day, monitoring uptime/gaps, median and P90 latency, burden and trade-offs; rule-of-three for zero-event uncertainty where appropriate. Don't infer medical effectiveness from staged events. Obtain informed consent, parental/mentor approval where required, anonymise participants, no dangerous trials, no fabricated user interviews/feedback. Follow feedback → change log.

Roadmap from PDF: December 3–31 setup/phone feasibility, E1/E3, 2–3 brands, 6–10 interviews and consent draft; Jan 15 2027 checkpoint E1/E3; Jan 1–Feb 21 sensing/fusion/check-in; Jan 18–Feb 28 backend/responder; Feb 15 staged end-to-end claim checkpoint; March 1–April 4 household trials (5 households ×14 days aspirational, minimum 3 households in risk register); March 15 burden checkpoint; April 5–14 frozen test/ablations; April 28 internal finish; PDF says March 11 registration and May 5 submission. Verify current official rules/deadlines. Solo owner may revise schedule explicitly, not the evidence or safety criteria silently.

## 9. Writing and coding standards (permanent, adopted 15 December 2026)

These apply to every file in the repository and to all future work. Aanya set them so the
project reads as hers and as engineering, not as generated text.

**Code comments.** Write a comment only when the code cannot say it, usually to explain why
something is done or what would go wrong otherwise. Do not explain obvious operations, add
decorative separators such as `// ----` or `// ====`, or keep generated boilerplate. A
comment is lowercase, uses punctuation only where it is needed for meaning, and reads as a
natural sentence rather than a compressed fragment.

```text
avoid:    // personal data. never commit.
instead:  // this file contains personal information so keep it out of github
```

Doc comments (KDoc, JSDoc) follow the same rule, so most have become plain `//` comments.
Python docstrings that double as command help text are left as they are, and so are string
literals that the program prints, because changing them changes behaviour.

**Documentation.** Use complete, natural sentences. Avoid em dashes and unnecessary hyphens,
robotic or overly condensed phrasing, generic introductions, exaggerated claims and
repeated summaries. Explain why a decision was made, not only what it is.

**Branding and disclosure.** No Claude or other AI branding, generated author headers or
"generated with" lines in source files or in anything the app shows. Keep accurate Git
history, licences, copyright notices, experimental provenance, and the Technovation
disclosure of AI assistance (for example the authorship line of the 12 December audit).

**Records are history.** Decision records, experiment analyses, the audit and the M5
specification are append-only evidence, so they keep the style they were written in. New
records and every living document (this file, READMEs, protocols still in use) follow the
standards above.

**Style changes never touch behaviour.** A cleanup is its own commit, separate from
functional work, and it is checked by comparing the code with comments and whitespace
removed against the previous commit, which must be identical.

## 10. How to work with Aanya and ChatGPT

For every significant change:

1. Read relevant architecture section and current code/tests. State the problem, acceptance criteria and the smallest proposed change. Clearly label your assumptions/deviations. Ask before consequential design/scope/privacy/cost/deployment changes, not every routine code edit.
2. Implement idiomatic, understandable Kotlin or other planned language in existing files; small commits, no unnecessary libraries, no unrelated formatting rewrites. Preserve behavior and tests. Explain formulas, units, boundary conditions, numerical choices and trade-offs in plain language; don't drown code with decorative comments.
3. Run the relevant tests and full regression suite; capture actual results, duration and failures. For experiments use reproducible seeds, procedures and raw logs; distinguish synthetic, simulation, real device and participant evidence. If hardware/data/network unavailable, report exactly what could not be verified. Never manufacture successful results.
4. Provide a compact handoff after each completed milestone for ChatGPT independent review. Include changed paths, diff/commit ID, architecture references, choices, actual results and exact commands, bugs/fixes, outstanding limitations and next priority. Do not start another major feature without agreement. Push only when approved; tell Aanya whether local changes are committed/pushed. GitHub is shared source of truth after push; don't assume ChatGPT sees local edits or has connector access.
5. Maintain an additive engineering decision record in **`docs/decisions/`**, which now exists with an index in its `README.md` and records 0001-0006 (M5 contract, negative-evidence asymmetry, threshold unification, canonical DESIGN.md, routine privacy, alarm segmentation). Specifications live in `docs/specs/`, audits in `docs/audit/`, and reproducible simulation studies in `eval/`. Append; never rewrite a record. Each carries date, alternatives, rationale, tests, risks and approval status. Aanya maintains her separate working log; do not replace/rewrite it. Provide append-only notes with enough detail for her log, especially math derivations, experiment tables, and evidence paths. No invented personal reflections; explain what was AI-assisted vs owner-performed. For figures, give concise data tables/formulas, units and measured/synthetic labels; Aanya will produce charts herself unless requested.

### Milestone report template (use this in your replies)

```text
Date / milestone:
Architecture sections and requirements:
Current baseline (branch/commit, test count):
Files changed and why:
Math/engineering changes (formula, units, invariants, complexity):
Actual commands and results (passed/failed/skipped, duration, raw evidence):
Bugs discovered / root cause / fix:
Provisional assumptions or architecture deviations:
Safety, privacy and untested cases:
What Aanya should review or test herself:
Git status (local/committed/pushed; no secrets):
Next smallest task / remaining blockers:
```

**First action:** read the two supplied specification files, inspect live repository and run the baseline tests. Report the audit and next proposed implementation. Do not restart SOSwitch, implement a separate design, invent a completed feature, or begin by training a model before confirming existing work. Keep the original architecture and the feasibility gates central throughout the project.
