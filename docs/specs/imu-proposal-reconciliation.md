# IMU baseline and Claude Chat's proposal, reconciled

Written on 25 December 2026. This compares the engineering baseline (commit `249e5c4`,
`docs/specs/imu-features-v1.md`, with the non finite sample fix of `1b237aa`) with Claude
Chat's research proposal, specification v1 and its v2 revision, preserved in
`docs/research/imu-proposal-claude-chat/`. Nothing here is approved and no Kotlin was
changed to follow the proposal. The decisions the migration needs belong to Aanya, and the
mathematics to Claude Chat and ChatGPT's review.

## How the comparison was checked

`eval/imu/proposal_comparison.py` does two things on the proposal's 38 synthetic streams.

It runs the baseline on every stream, with the reach rule of the Kotlin extractor applied, so
the two sets of features can be read side by side. The output and a JSON copy are in
`~/Desktop/SOSwitch-Evidence/2026-12-25-imu-proposal-comparison/`.

It also recomputes the proposal's v1 features from the report's text, written without
reading the proposal's Python, at the peak time the proposal itself found, and compares them
with `expected_v1_historical.json` at a relative and absolute tolerance of 1e-9. Of 13
candidates and 11 fields, **142 of 143 values agree**. The one disagreement is the free fall
duration of TV05, 0.38 s against the expected 0.40 s. The run has 20 samples below 0.35 g
from 5.00 s to 5.38 s and the next sample, at 5.40 s, is the impact. Measured from the first
to the last low sample the run is 0.38 s; measured to the sample that ends it, 0.40 s. The
report's wording allows both, so this is a definition for v2 to state, not an error in
either reading.

The proposal's own 18 v2 tests also pass here (see the README in the preserved folder). The
trigger, clustering, supersession, watermark and emission timing were not independently
reproduced, only taken from the proposal's expected files.

## Reconciliation table

| Area | Baseline 249e5c4 | Proposal v1 | Proposal v2 | Measured difference on the fixtures |
|---|---|---|---|---|
| Units and magnitude | m = ‖a‖/g0, g0 = 9.80665 | same | same, plus σ_vec = √(var ax + var ay + var az)/g0 for blocks | m_peak agrees on all 13 shared candidates |
| Filtering | `GravityFilter` exists, gain Δt/(τ+Δt) with the measured Δt, τ = 1 s, no reset after gaps. The extractor does not use it; orientation uses window means | no filter, timestamps only | keep a gravity filter for logged orientation only, exact gain 1 − e^(−Δt/τ), reset after gaps over 0.25 s | none, because the extractor never used the filter |
| Trigger | first sample with m strictly above 2.5 g | m ≥ 1.4 g | rising edge, gate is a parameter, log both 1.4 g and 2.5 g | TV16 (sit like, peak between 1.4 and 2.5 g) and the seven trigger and cluster boundary streams give a candidate in the proposal and none in the baseline |
| Peak | largest sample within 0.5 s of the crossing, earliest on ties | largest within a 0.75 s cluster, earliest on ties | a larger later peak supersedes and retracts the earlier candidate | same tp on every stream both detect; ADV_C and BND_after_cluster give the proposal a second candidate the baseline does not open |
| Pre impact minimum | min m over [tp − 1, tp) | same | null when the window is not covered | agrees 13 of 13 |
| Free fall | none | longest run below 0.35 g, broken by a gap over 0.10 s; d_drop = ramp(T_ff; 0.10, 0.25) | null pre features when coverage is missing | TV05: 0.38 or 0.40 s, see above |
| Pre impact activity | none | σ_pre over [tp − 3, tp − 1), n ≥ 10 | same with coverage | agrees 13 of 13 |
| Orientation | arccos with clamp of the mean vectors over [tp − 3, tp − 2) and (tp + 2, tp + 3], zero norm guard 1e−9 | atan2(‖u×v‖, u·v) over [tp − 2, tp − 1) and [tp + 2, tp + 4), null if n < 5 or either norm below 0.5 g | logged only | ADV_F (rotation at constant magnitude): baseline 143.81°; the proposal emits no v1 angle there |
| Jerk | max \|Δm\|/Δt of consecutive samples over [tp − 1, tp + 0.5] | max ‖Δa‖/(g0 Δt) with Δt in [5, 100] ms over [tp − 0.5, tp + 0.5] | fixed lag J_τ with τ = 50 ms, logged only | TV05 398.98 against 401.02 g/s; equal where the impulse lies along one axis (TV04 100, TV08 390.60) |
| Post impact stillness | population std of m over (tp + 1, tp + 3], one window | 18 one second blocks from tp + 2 to tp + 20, each still, mid or active; f_valid, f_still, median std | σ_vec per block, implausible blocks (\|mean m − 1\| > 0.10 g), checkpoints at tp + 10 and tp + 20 | TV06 (drop then movement): baseline reports a candidate with stillness 0 because movement starts after its window; v1 rejects it |
| Coverage and validity | invalid if any gap over 100 ms in [tp − 3, tp + 3], or the signal does not reach 3 s either side | a block is valid with n ≥ 10 and no gap over 0.25 s counting its edges; stillness needs f_valid ≥ 0.8 | edge crossing coverage cov(a, b, G) | TV14, ADV_D and ADV_D2 are invalid in the baseline (no 3 s of history); the proposal emits an IMPACT with null pre features |
| Saturation | none | flag at 0.98 × maxRange | same, plus constantly saturated blocks | TV12 peak 7.84 g, flagged by the proposal only |
| Bad input | out of order and duplicate timestamps counted and dropped; non finite values dropped since `1b237aa` | invalid, duplicate and out of order counters | adds a watermark and late samples | on TV10, TV11 and TV13 the baseline gives the same peak, pre impact minimum and jerk as on the clean TV04 |
| Timing | a feature vector once the signal reaches tp + 3 s; no evidence is emitted | IMPACT and STILLNESS at tp + 20 s, 1 Hz timer, process death loses the candidate | IMPACT at cluster close, POST increments at tp + 10 and tp + 20, RETRACT on rejection, three timestamps per event | not comparable, the baseline emits no evidence |
| Score | placeholder `imu-placeholder-unvalidated`: IMPACT 2.0, IMMOBILITY 1.2 if stillness below 0.05 g, not wired into the service | w_imp = 2.0 ramp(m_peak; 1.4, 3.0)(1 − 0.5 d_drop), w_still = 1.5 ramp(f_still; 0.5, 0.9), uncalibrated | engine contract B2.12: sum by candidate, decay by candidate age, IMPACT alone never causes a check in | both uncalibrated, neither is evidence of detection accuracy |

## What can be reused

Kept as they are: `ImuSample`, `Vector3`, `ImuMath.svm`, `toG`, `populationStd` and
`meanVector`; the bounded buffer and trimming in `ImpactCandidateDetector`; the out of order
and non finite counters; the golden vector test pattern with an independent Python reference;
and `eval/imu/proposal_comparison.py`, which becomes the three way check the v2 handover
asks for once a Kotlin v2 exists.

Needing modification under v2: the gate and peak search (rising edge, cluster, supersession);
validity (gap rule replaced by coverage); stillness (blocks instead of one window); jerk and
orientation (new definitions, logged only); saturation; the gravity filter gain and reset if
it is kept; and the output, which changes from one feature vector to IMPACT, POST and RETRACT
events with three timestamps.

Not an IMU change at all: B2.12 asks the fusion engine to sum evidence by candidate and decay
by candidate age. `FusionEngine` deduplicates by source and group today, so B2.12 is a change
to the detection architecture and needs its own decision record and Aanya's approval.

## Migration plan, waiting on approval

Nothing below starts until v2 is reviewed by ChatGPT and Aanya authorises it.

1. Answer the handover's first question: the Kotlin gain is the backward Euler form
   Δt/(τ + Δt) with the measured interval and τ = 1 s, with no reset after a gap. At 20 ms
   that is 0.01961 against the exact 0.01980, and the extractor does not use the filter.
2. Branch from `1b237aa`. Keep every 249e5c4 test, moved behind a `legacyPartIV1` name so the
   baseline stays runnable and its archived numbers stay reproducible.
3. Port v2 one section per commit in the handover's order (B2.1, B2.5, B2.7, B2.3, B2.8 and
   B2.9, B2.10, B2.11), each with the proposal's fixture expectations at relative 1e−12 and
   absolute 1e−9, and filter gain tests at 5, 20, 100 and 480 ms if the filter stays.
4. Port the proposal's 16 independent tests to Kotlin and run the three way check: Kotlin,
   the proposal's Python, and this repository's independent recomputation.
5. Only then, and only with its own decision, change the fusion engine for B2.12.

Placeholder and v2 scores stay unconnected to `DetectionController` throughout, by the
isolation rule in `app/src/main/java/com/soswitch/app/sensing/imu/ImuEvidenceGate.kt`.

## Questions for v2

1. Free fall run length: first to last low sample, or first low sample to the sample that
   ends the run (TV05 gives 0.38 or 0.40 s).
2. Whether f_still divides by valid blocks or by all 18 (the recomputation used valid blocks
   and agreed on every stream, but no fixture has both invalid and non still blocks).
3. The median of an even number of block stds: the recomputation used the mean of the two
   middle values and agreed, but this should be written down.
4. What a candidate with no 3 s of history should produce: the baseline calls it invalid, the
   proposal emits IMPACT with null pre features. Both are defensible; the engine has to know
   which one it receives.
