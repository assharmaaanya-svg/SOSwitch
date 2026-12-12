# 0010 — M5 v2 review: direction approved for shadow mode, automatic arming is not

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya, 12 December 2026, after an independent review of the full
  revision-2 specification and the simulation methodology
- **Specified in:** `docs/specs/m5-routine-model-v2.md` revision 3
- **Supersedes nothing.** Extends [0001](0001-m5-routine-data-contract-is-inadequate.md),
  [0005](0005-routine-history-stays-on-device.md),
  [0007](0007-m5-time-handling.md), [0008](0008-m5-is-an-override-not-fusion-evidence.md)

## Decision

The revised M5 direction is approved **for future shadow-mode implementation**.
**Automatic arming is not approved.** The implementation ships with automatic promotion
from shadow to armed disabled, and arming remains a manual, explicit decision until
empirical eligibility criteria exist.

Six questions settled:

1. **Category structure: C2, hour-of-day, accepted provisionally.** 168 hour-of-week
   *location* estimates; 24 hour-of-day pooled *scale* categories.
2. **The absolute floor is a first-class engineering and user-research parameter** — but
   the claim that it dominates ordinary daytime personalisation is **qualified**, and in
   fact corrected as wrong (correction C below).
3. **`z = 2.3263` is retained as a configurable experimental tuning constant.** It is
   never to be interpreted as a calibrated 99th percentile or a 1% false-alarm
   probability.
4. **No eligibility threshold is invented before trial data exists.** Explicitly labelled
   synthetic demonstrations are permitted independently of deployment eligibility.
5. **Routine history is preserved without silent re-indexing after a home-zone change**,
   and the stored value is a **zone identifier plus a configuration version**. A UTC
   offset alone is insufficient: `+04:00` is shared by several zones, and an offset cannot
   distinguish a zone change from an ordinary daylight-saving transition.
6. **No automatic multimodality detection yet.** With 13 observations per bin a modality
   classifier would itself be unreliable. Multimodal behaviour is to be investigated
   through chronological replay, shadow-mode results and user feedback.

## Four mathematical corrections, all verified before recording

### A. Rank-based resolution — imprecise, now separated into three quantities

Revision 2 called `1/(n+1)` an information-theoretic resolution limit. It is a **marginal
predictive probability**, correct under exchangeability and continuity, and not a
guaranteed conditional exceedance probability for a particular observed sample. Three
distinct quantities:

| Quantity | Value | Meaning |
|---|---|---|
| ECDF granularity | `1/n` | step size of the empirical distribution function |
| Marginal predictive exceedance | `1/(n+1)` | `P(X_new > sample max)`, averaged over samples |
| Distribution-free tolerance | `P(F(X₍ₙ₎) ≥ 0.99) = 1 − 0.99ⁿ` | confidence that the sample max covers 99% of the population |

The tolerance result is the one that bears on arming, and it is far more demanding.
`1 − 0.99ⁿ ≥ 0.95` needs `n ≥ ln(0.05)/ln(0.99) = 298.07`, so **299 independent
observations**. **At n = 13 the confidence is 12.25%.** Verified: n = 298 gives 0.949963,
n = 299 gives 0.950464.

### B. Episode dependence — correct, but must not be hard-coded

The affine identity `y_k = E_k − S` is right for hours fully contained in an episode, and
perfect correlation follows when end times are fixed and the start has non-zero variance.
But the measured **5× effective-sample-size reduction is specific to that simulated
process and estimator** and must not become a hard-coded divisor. Separate days may also be
dependent, so empirical evaluation must use **chronological or clustered resampling**
rather than assuming distinct dates are exchangeable. Hour-boundary handling now specifies
**half-open intervals**, anchors exactly on a boundary belonging to the later bin, and the
**left-hand limit** of the gap immediately before an activity reset — a supremum not
attained in the interval, which a sampled series misses unless completed gaps are offered
as candidates when an anchor arrives.

### C. The floor does NOT bind at the nominal configuration — revision 2 was wrong

`25 × exp(2.3263 × 0.75) = 143.11 min`, well above the 60-minute floor. Verified, along
with p = 0.95 → 85.84 min and p = 0.90 → 65.37 min, none of which bind.

Revision 2 generalised from part D of the cap study, where a median threshold of exactly
60.0 min appeared **only for heavy-tailed and bimodal families at sub-nominal targets**.
The cause is now identified: a MAD-based scale estimator measures the core, not the tail,
so the MAD-implied σ̂ at unit variance is 0.999 for normal but 0.654 for Student-t(3),
0.725 for Laplace and 0.648 for the bimodal mixture, and 1.285 for the bounded uniform.
The floor binds only where a sub-nominal target meets a law whose robust scale understates
its spread. The claim is not generalised to the nominal configuration.

### D. The cap — "identical on every metric" was wrong, and the correction favours the cap

If the cap binds in 0.2–5.6% of replications, the thresholds differ in those cases, and
unchanged aggregate medians establish nothing. `eval/m5/cap_paired_verification.py` first
confirms with a forced-binding control that `max(raw, FLOOR)` and
`min(max(raw, FLOOR), CAP)` are genuinely separate paths, then inspects unrounded paired
differences:

- **13 to 337 thresholds change per family** (0.2–5.6%).
- Where the cap binds it removes a **median 93–193 minutes** of detection delay, and in the
  worst observed case **2781 minutes, over 46 hours**.
- The cost is at most **0.0017** added exceedance, and exactly **zero** under the bounded
  family.

**Corrected conclusion: the cap is rarely active and highly consequential when active.**
Keep it as a guard against pathological estimates, and describe it by its conditional
effect, not its average effect. The aggregate medians were unchanged because the cap only
lowers thresholds already far out in the upper tail of the estimate, where realised
exceedance is near zero either way — the statistics were hiding the effect, not measuring
it.

The separate revision-1 claim that the cap rescues the light-tail failure **remains
retracted**: under the bounded law the cap binds most often of all, 5.6%, yet
Δexceedance is exactly zero, because 480 min is still far above the ~92-minute support
maximum.

## Engineering corrections recorded

- **Zero-valued durations** are stored unmodified; a floor `log(max(y, 0.5 min))` is
  applied at the transform only. A bin with more than 20% of observations at the floor
  does not contribute a scale estimate. Negative durations are a defect, rejected and
  logged, never clamped.
- **Both activity anchors are required consistently.** If either is missing the pathway is
  unavailable; the minimum is taken only when both are present.
- **Physical monitoring loss, a missing anchor and missing routine history are three
  different things**, and only the first two concern the watchdog.
- **90% coverage does not bound the gap-estimation error.** A missed activity reset
  inflates the inferred duration even after monitoring resumes, by the whole unobserved
  span. The bias is therefore **bidirectional and unbounded upward**.
- **Activity anchors are invalidated across unobserved intervals** unless their continued
  validity can be positively established, which in the current design it cannot be.
- **Historical observations must be collected under appropriate home-context conditions**,
  or the baseline learns a mixture of at-home and away behaviour.
- **Stage, home availability, anchor availability and monitoring coverage are separate
  fields**, so simultaneous conditions cannot mask a coverage fault behind a statistical
  one. `status` becomes a derived display summary.
- **Zero MAD**, and **a pooled category with too few valid per-bin scale estimates**, both
  have defined behaviour: no scale estimate, `INSUFFICIENT_HISTORY`, null threshold, and
  **no** fallback to a wider category.
- **Every numeric parameter is provisional**, the 60-minute floor, 480-minute cap, 18-hour
  bound, 13 and 90 observation-day requirements and 26-observation retention included.
- **On-device routine data is excluded from cloud backup and device transfer.**
  Implemented in this revision: the application had `allowBackup="true"` with both rules
  files at Android Studio's commented-out template defaults. Diagnostic exports are
  covered by the same rule.
- **Zero shadow-mode check-ins is not evidence of a dead detector.** A regular person
  should produce zero. Capability requires independently labelled injected inactivity
  scenarios; shadow mode measures burden only.
- **The threshold is not an unconditional detection-delay guarantee.** It bounds delay only
  while the pathway is available and armed.
- **§9.1 corrected:** deleting the enum constant with a reference remaining is a compile
  error; deleting only the `FusionConfig` mapping **compiles and throws at runtime**. Both
  go in one commit.
- **The numerical-equivalence experiment is preserved**, and the post-removal five-group
  result is archived **alongside** the six-group figure, never over it.

## Development scope

No further large M5 research cycle and no extensive production implementation at this
stage. The theoretical work is sufficient for a defensible preliminary statistical
architecture; further refinement waits on real phone activity data.

Next priorities, in order: **Experiment 006 retrieval and analysis; whether the partial
wake lock meaningfully improved background coverage; formal E1; E3 infrastructure; then
privacy-preserving routine data collection once monitoring reliability permits.** The
143-test baseline is preserved.

M5 remains an experimental, unavailable or shadow-mode pathway until its empirical
eligibility requirements are established. No real-world emergency detection accuracy is
claimed from simulations or automated tests.
