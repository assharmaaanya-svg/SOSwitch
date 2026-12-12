# Handover audit — 12 December 2026

Prepared by Claude (AI implementation partner) at the start of the handover session.
Owner: Aanya. Nothing in this file was committed, pushed or changed in the app:
this session only read the repository and ran the existing tests.

## 1. Baseline (measured, not assumed)

| Item | Value |
|---|---|
| Branch | `main`, equal to `origin/main` |
| HEAD | `b2c8188` ("Implement live developer diagnostics and Night Sky design system") |
| Working tree | **dirty** — the whole detection core and all 11 custom test classes are uncommitted |
| Command | `./gradlew :app:testDebugUnitTest --rerun-tasks --console=plain` |
| Toolchain | Gradle 9.6.0, AGP 9.5.3, Kotlin 2.2.10, compileSdk/target 37, minSdk 26 |
| **Result (read from JUnit XML)** | **117 tests, 0 failures, 0 errors, 0 skipped**; per-class times sum to 1.432 s |
| Evidence archived to | `~/Desktop/SOSwitch-Evidence/2026-12-12-handover-baseline-117-tests/` |

Per class: AlarmIntegration 13 · AlarmPatternDetector 15 · ArchitectureScenario 3 ·
DeadlineRegression 10 · DecisionEngine 13 · DetectionController 13 · EvidenceDecay 7 ·
Example 1 · FusionEngine 8 · FusionEquivalence 4 · ResponseTimeCalibration 15 ·
VerificationGate 15.

`@Test` methods counted in source: 117. Matches the XML, so no test is silently
disabled or ignored.

**Scope limit.** All 117 are pure-JVM tests over synthetic inputs. They establish
numerical and state-machine correctness. They are not a measure of emergency-detection
accuracy, and must never be reported as one.

## 2. Reconciliation with CLAUDE.md

| CLAUDE.md said | Actual |
|---|---|
| Architecture PDF is `... (1).pdf` | Only `... (2).pdf` is present. Verified by content as the **correct revised phone-only** document: decision D3 of 9 Dec 2026, Part IX "Hardware (removed)". Used it on that basis; filename needs correcting in the handover. |
| `DESIGN.md` "may already exist under `app/DESIGN.md`" | Exists at **both** paths, byte-identical. Duplicate source of truth — a future edit to one will silently diverge. |
| Last pushed checkpoint `b2c8188`; later work "not independently confirmed pushed" | Confirmed: `b2c8188` is HEAD and matches `origin/main`. **No detection-core work is committed.** `git stash` is empty. One unrelated hazard: `VerificationGateTest.kt` is staged as a deletion from `src/main` and is present untracked in `src/test` — correct outcome, but the fix is not yet committed, so it is one `git checkout` away from being lost. |
| `VerificationGateTest` in `src/main` bug "resolved by moving to src/test" | Confirmed resolved and preserved. |
| `RoutineModel.kt` "implementation/build NOT confirmed" | Present and compiling. **Not complete** — see §3. |
| `AlarmIntegrationTest` 13 tests, "expected total 117 if implemented; no actual report supplied" | Confirmed implemented and passing. 117 is now measured, not expected. |
| T_c worked example "ceil may yield 39601 ms from rounding" | The exact value is **39600 ms**. `1.5 × 26.399999999999999 = 39.59999999999999`, `ceil(39599.99999…) = 39600`. The test asserts the range `39600..39601`, which passes but hides the exact value. |

## 3. M5 (personal routine model) — NOT complete

`RoutineModel.kt` compiles and is self-consistent, but:

1. **No tests at all.** There is no `RoutineModelTest.kt`. M5 is the only module in the
   detection core with zero test coverage. The PDF's Example 5 (Tuesday 10:00, bin 34,
   P99 = 95 min, gap = 130 min) is not reproduced anywhere.
2. **No integration.** Nothing calls `RoutineModel`. Grep for its symbols outside its own
   file returns only `EvidenceGroup.ROUTINE` and its `FusionConfig` entry — a group with a
   τ and a κ and no producer. The inactivity path of the state machine
   (`inactivityRule(t)` in the Part VI.4 pseudocode) does not exist in
   `DetectionController`.
3. **No persistence, scheduling or history collection.** Nothing writes
   `RoutineObservation`s, so the model can never have history on a real phone.

So: alarm integration is complete and tested; M5 is a tested-nowhere, called-nowhere
leaf. The honest status is "M5 core arithmetic drafted", not "M5 implemented".

## 4. Defects and weaknesses found

Ordered by how much they threaten the scientific claim or user safety.

### 4.1 M5's data type makes the central statistical claim uncomputable (design defect)

`RoutineObservation(hourOfWeek, inactivityMinutes)` carries **no day or date identity**.
F5 and Part V claim an inactivity gap beyond "the person's own 99th percentile for that
hour-of-week bin". With no day identity the model cannot tell 100 independent Tuesdays
from 100 readings inside one Tuesday hour.

At a one-per-minute observation cadence an hour-of-week bin receives 60 samples per week,
so `minimumSamples = 100` is reached after **1.67 weeks — about 2 realisations of that
bin**, not 100. Worse, a single long inactivity episode contributes ~60 near-identical
large values, so those samples are strongly autocorrelated and the upper tail is
dominated by within-episode correlation rather than between-day variation.

Consequence: the stated 1%-per-bin false-alarm interpretation is not supported, and no
amount of test-writing fixes it while the type lacks a day key.

### 4.2 The P99 estimator uses only the top two order statistics

**Corrected 12 Dec 2026 by Aanya.** An earlier version of this section stated the
interpolation weights the wrong way round. The correct derivation follows.

`ResponseTimeCalibration.percentile` computes, zero-based,
`h = p(n−1)`, `i = ⌊h⌋`, `j = ⌈h⌉`, `q = x[i] + (h−i)(x[j] − x[i])`.

For n = 100 and p = 0.99:

```
h = 0.99 × 99 = 98.01      i = 98      j = 99      h − i = 0.01
P99 = x[98] + 0.01 × (x[99] − x[98])
    = 0.99 × x[98] + 0.01 × x[99]
```

Zero-based, `x[99]` is the 100th order statistic (the maximum) and `x[98]` is the
second-largest. So

> **P99 = 0.99 × second-largest observation + 0.01 × maximum observation.**

The estimate is therefore dominated by the **second-largest** observation, with the
maximum contributing only 1%. Verified numerically: for 98 values 1…98 plus a
second-largest of 500 and a maximum of 10 000, the function returns 595.0, matching
0.99 × 500 + 0.01 × 10 000.

The substantive weakness is unchanged by the correction, and it is threefold:

1. **The estimate rests on two order statistics.** At n = 100 only `x[98]` and `x[99]`
   enter it at all; the other 98 observations have no influence beyond determining the
   ranking. n ≈ 1000 would be needed before P99 rests on roughly 11 order statistics.
2. **It cannot extrapolate.** `q` is a convex combination of two sample values, so
   `q ≤ max`. The estimated 99th percentile can never exceed the longest gap ever
   observed, however short the record.
3. **Variance is high and, under the dependence described in §4.1, the effective sample
   size is far below n.** Both of the two order statistics the estimate depends on may
   come from the same inactivity episode, in which case the threshold is set by one
   behavioural event rather than by the distribution of many.

This is an estimator-choice weakness, independent of §4.1 but compounded by it.

### 4.3 "Away from home" and "coverage lost" are collapsed into one status

```kotlin
isAtHome != true || !monitoringCoverageAvailable -> RoutineStatus.CONTEXT_UNAVAILABLE
```

Three materially different conditions become one value:

- **away from home** — a benign explanation. PDF VI.5 Example 5: "If the phone has left
  home Wi-Fi, she is probably out. No check-in."
- **home unknown** (`null`) — genuinely unknown; must not imply safety.
- **coverage lost** — an F7 condition that should make the backend watchdog tell the
  circle "protection offline".

Part VI.3 and CLAUDE.md both require coverage status to be kept separate from the
incident workflow. Returning `CONTEXT_UNAVAILABLE` does at least avoid *implying safety*,
which is the safe direction, but the caller cannot act correctly on it. This must be
split before M5 is wired to the verification gate.

### 4.4 Missing activity anchors cannot be expressed

`minutesSinceMotion` and `minutesSincePhoneUse` are non-null `Double` with
`require(>= 0.0)`. There is no way to say "never observed". A caller with no motion
anchor must pass either `0.0`, which silently suppresses detection forever, or a large
number, which fabricates evidence. CLAUDE.md's rule that "missing activity anchors must
not imply safety" cannot currently be honoured by any caller.

`currentGap = min(motion, phoneUse)` is itself correct — it encodes the conjunction
"has not moved **and** has not been used" from Example 5, and is the conservative choice.

### 4.5 Correlation discount is applied to positive evidence only (mathematical asymmetry)

`FusionEngine` applies κ to co-firing *positive* evidence but sums *negative* evidence at
full weight. `G_response` is defined in Part VI.1 as "Unlock, screen use, steps, normal
speech" — four signals that a single physical act produces at once, grouped precisely
because they are correlated. Under the current rule one unlock event scoring
(−3.0, −1.0, −1.0) contributes **−5.0**; the symmetric correlation-aware treatment would
give −3.0 + 0.30 × (−2.0) = **−3.6**. A 1.40 log-odds difference, in the direction that
**suppresses** check-ins — i.e. the direction that can mask a real emergency.

This matches the Part VI.4 reference sketch (`combine()` filters `e.λ > 0`, and
`Σ negatives(t)` adds the rest raw), and that sketch is explicitly labelled untested. So
the code is faithful to the document but the document's asymmetry is unjustified and
undocumented in code. It is listed in CLAUDE.md as "negative dependence … unresolved".
**Recommendation: leave the behaviour unchanged for now** — changing it moves the
operating point and needs κ estimated from development data (VI.6 step 2) — but record it
and add a characterisation test so the asymmetry is visible rather than accidental.

### 4.6 Alarm pattern requires no temporal spacing between beeps

`AlarmPatternDetector` counts `distinct()` exact-millisecond timestamps in an inclusive
`[now − 10000, now]` window and fires at 3. Part IV.2 requires "repeated tonal beeps" and
warns "a single beep from the TV should not count". Three classifier frames 10 ms apart,
from **one** physical beep onset, satisfy the current rule. Conversely two genuinely
distinct beeps landing on the same millisecond collapse to one. A real smoke alarm's
T3 pattern beeps at roughly 1 Hz, so a minimum inter-beep spacing (order 200 ms) is both
physically justified and currently absent. The window is also 10.001 s inclusive rather
than 10 s.

### 4.7 `DecisionConfig` ships a default no specification supports

`DecisionConfig()` defaults to `checkInThreshold = 5.0`. The architecture's illustrative
integrated value is θ_check = **2.5** (VI.5), which is what `DetectionController`
passes explicitly. The 5.0 default is reachable by any other caller — including
`DecisionEngine.evaluate(score)` with no config — and `DecisionEngineTest` exercises it.
Two thresholds in the codebase, only one of which traces to the document.

### 4.8 `DetectionResult.decision` misreports alarm-triggered check-ins

On the alarm path the state becomes `CHECK_IN` while `decision` still reports the fusion
label, typically `CONTINUE_MONITORING`, because the alarm rule is deliberately
independent of the fusion threshold. The returned value therefore contradicts the action
taken. Already noted in CLAUDE.md; the fix is to surface the reason and the action, not
to bend the fusion label.

### 4.9 Documented deviations, confirmed present

- **Evidence horizon.** `DetectionController.removeExpiredEvidence` drops at
  `age >= 5 × τ_group`; the Part XVI.4 sketch uses a single global
  `horizonMs = 5 × max(τ)`. Group-specific expiry is defensible and arguably better, but
  it means negative evidence in a short-τ group (RESPONSE, τ = 60 s) expires 10× sooner
  than IMPACT evidence, which can make the score **rise** and cross the threshold with no
  new evidence at all. `FusionEngine` applies no horizon of its own.
- **Timeout precedence.** `VerificationGate` resolves an expired window to `ALERTING`
  *before* reading the event, so a genuine `USER_OK` arriving at or after the deadline is
  discarded. The Part VI.4 pseudocode lists the response check first. The half-open
  window `[entry, deadline)` is a reasonable provisional choice, but it is **not** PDF
  policy and it can discard a real answer; it needs captured event timestamps (not
  processing timestamps) before any real alert is ever sent.
- **Sixth correlation group.** `ROUTINE` is not in the PDF's five groups
  (`{IMPACT, IMMOBILITY, VOICE, ALARM, RESPONSE}`, XVI.4). Its τ = 300 s / κ = 0.30 are
  invented, not illustrative values from the document. Note the double-counting hazard
  the architecture implies: routine inactivity and post-impact immobility measure
  overlapping things.
- **Eight states.** Implemented: 8. The VI.3 diagram caption says 7 while its table names
  8. Implementation is defensible; the document is internally inconsistent.
- **Six of twelve events are no-ops.** `RESPONDER_ACKNOWLEDGED`, `RESPONDER_RELEASED`,
  `INCIDENT_RESOLVED`, `COVERAGE_LOST`, `USER_PAUSE`, `RESUME` all fall through to
  `else -> current`. `ALERTING` is terminal. Expected at this stage, but the enum
  advertises a state machine that does not exist yet.

### 4.10 Privacy conflict, unresolved — needs the owner's decision

Part V's M5 row says "Phone, **synced to backend**". The Part XIII privacy inventory says
routine histograms: "Where it lives: Phone · **Leaves the device? No** · Retention: until
reset". These contradict each other. The privacy inventory is the stricter and, for an
older-adults health product under UAE health-data rules, the defensible reading.
**Recommendation: keep routine histograms on-device only**, and record it as a decision.
No code transmits anything today, so nothing is at risk yet.

### 4.11 Smaller items

- `RoutineConfig` accepts `percentileProbability = 0.0` (threshold becomes the minimum)
  and `minimumSamples = 1`. Validation is too permissive for a safety parameter.
- `RoutineModel` borrows `ResponseTimeCalibration.percentile`. Numerically identical
  definition, but it couples M5's statistics to a class about onboarding drills: a change
  to T_c percentile semantics would silently change M5. A shared percentile utility
  belongs in its own file.
- `calculateHourOfWeek` uses Monday = 1 … Sunday = 7. This matches
  `java.time.DayOfWeek.value` but **not** `java.util.Calendar.DAY_OF_WEEK`, where
  Sunday = 1. A caller using `Calendar` would be off by a day with no error. Undocumented.
  No time-zone or DST handling exists.
- Negative evidence is barely tested: `EvidenceGroup.RESPONSE` appears in exactly two
  test files. PDF Example 2 (phone dropped then unlocked, −1.0655678) is **not**
  reproduced in `ArchitectureScenarioTest`, which covers only Examples 1 and the κ = 1
  comparison.
- Duplicate `DESIGN.md` at root and `app/`.

## 5. Checked and found correct

- `FusionEngine`'s single-pass accumulator is equivalent to the sorted reference rule
  `l₍₁₎ + κ Σ_{j≥2} l₍ⱼ₎`, including ties (equal values go to the additional sum) and
  exact zeros (ignored, contributing to neither side). `FusionEquivalenceTest` backs this
  with 12,001 generated cases inside 4 JUnit tests — 4 tests, not 12,001.
- `ArchitectureScenarioTest` reproduces PDF VI.5 Example 1 exactly: 2.45 at t = 0 (no
  check-in at θ = 2.5) and 2.943859 at t = 45 s (check-in), plus the naive-addition
  κ = 1 contrast at 3.5.
- Repeated `CHECK_IN_REQUIRED` while in `CHECK_IN` does **not** extend the deadline, and
  repeated `EXPLICIT_HELP` inside `CANCEL_WINDOW` is ignored. Both hazards CLAUDE.md
  warned about are already handled.
- Deadline arithmetic uses `Math.addExact`, so overflow throws instead of wrapping.
- `ProtectionService` and `AndroidManifest.xml` match the CLAUDE.md snapshot exactly:
  dual-clock columns `elapsed_ms,awake_ms,sleep_ms`, non-reference-counted
  `PARTIAL_WAKE_LOCK` tagged `SOSwitch:Monitoring` with a 40-minute timeout, released in
  `onDestroy`, `WAKE_LOCK` added to the manifest.
- Night Sky tokens in `Color.kt` match DESIGN.md §5 value for value, in both themes. The
  type scale in `Type.kt` matches §4 (34/28/20/18/16 sp, ~1.4× line height, two weights,
  `FontFamily.Default` still provisional). No new user-facing screen was added, so
  DESIGN.md's sketch-first rule has not been breached.

## 6. Could not be verified in this session

- **Experiment 006** (partial wake-lock, 9 Dec ~19:10 GST). No Android device is
  attached: `adb devices` lists none. The CSV has not been retrieved and the result
  remains **pending**, exactly as CLAUDE.md records it. Nothing about its outcome should
  be stated until the raw file is on the laptop.
- **E1 and E3**, December's actual gates, remain untouched. Preliminary experiments
  001–006 are not E1/E2 completion.
- No ML model exists for M1–M4, and no dataset has been obtained, so no accuracy figure
  of any kind can be quoted.
- Android instrumented tests were not run (no device). Lint was not run.

---

## 7. What was done about these findings, same day

Added after the audit was reviewed, 12 December 2026. The audit above is a
point-in-time record and is not rewritten, except for the correction noted in §4.2.

| Finding | Action |
|---|---|
| §4.1 M5 data contract | Decision [0001](../decisions/0001-m5-routine-data-contract-is-inadequate.md). Full suite deliberately **not** written. Targeted characterisation tests instead, split stable/inadequate. Replacement specified in [`m5-routine-model-v2.md`](../specs/m5-routine-model-v2.md), **not implemented**, awaiting approval. |
| §4.2 P99 estimator | Derivation **corrected** (weights were reversed). Quantified by simulation in [`eval/m5/`](../../eval/m5/): the v1 estimator delivers 5.7× the intended check-in rate at 13 weeks of data. Replacement estimator proposed and its failure mode tested. |
| §4.3 collapsed statuses | Six-value status taxonomy proposed, separating away / unknown-home / no-coverage / insufficient-history, with coverage loss routed to the watchdog. Spec §5. |
| §4.4 missing anchors | Nullable anchors proposed; any missing anchor makes the pathway unavailable. Spec §4. |
| §4.5 negative-evidence asymmetry | Decision [0002](../decisions/0002-keep-positive-only-correlation-discount.md). Behaviour **unchanged** deliberately. Characterised in `NegativeEvidenceCorrelationTest`, including a case where the choice of rule decides the outcome at θ = 2.5. Added as a fifth arm to the Part VI.8 ablations. |
| §4.6 alarm beep segmentation | Decision [0006](../decisions/0006-alarm-pathway-needs-event-segmentation.md). Gap characterised in both directions in `AlarmSegmentationCharacterisationTest`. Segmentation design specified; parameters provisional until E6. |
| §4.7 `DecisionConfig` default 5.0 | **Fixed.** Decision [0003](../decisions/0003-unify-check-in-threshold-at-2.5.md): 2.0/2.5 everywhere, controller uses the shared defaults, two regression tests added. |
| §4.8 `decision` misreports alarm check-ins | Recorded in 0006. Not yet fixed; the fix is to surface reason and action, not to bend the fusion label. |
| §4.9 documented deviations | Unchanged, still documented. The RESPONSE-expires-sooner-than-IMPACT consequence is now pinned by a test. |
| §4.10 privacy conflict | **Resolved by the owner.** Decision [0005](../decisions/0005-routine-history-stays-on-device.md): routine history and derived distributions stay on-device. |
| §4.11 duplicate `DESIGN.md` | **Fixed.** Decision [0004](../decisions/0004-root-design-md-is-canonical.md): root is canonical, `app/DESIGN.md` is a pointer. |
| §4.11 PDF Example 2 untested | Still untested in `ArchitectureScenarioTest`. `NegativeEvidenceCorrelationTest` now exercises negative evidence substantially, but the −1.0655678 dropped-phone case itself remains a gap. |
| §4.11 percentile coupling, `calculateHourOfWeek` day convention, permissive `RoutineConfig` | Carried into the v2 specification rather than patched in v1. |
| §6 Experiment 006 | **Still pending.** No device attached. Unchanged. |

Test baseline moved from 117 to **143 tests, 0 failures, 0 skipped**, and
`:app:assembleDebug` succeeds. Evidence at
`~/Desktop/SOSwitch-Evidence/2026-12-12-characterisation-143-tests/`.

**December's priorities are unchanged by any of this.** E1 (72 h service survival) and
E3 (push delivery latency) remain the gates that decide whether the phone-only
architecture is feasible, and neither has started. The mathematical work above was done
because no device was attached, not because it outranks them.
