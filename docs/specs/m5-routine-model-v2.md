# M5 routine model — revised specification (v2)

- **Date:** 12 December 2026
- **Status:** **PROPOSAL. Presented for Aanya's approval. Not implemented.**
- **Supersedes:** the v1 arithmetic in `RoutineModel.kt`, which stays untouched until
  this is approved
- **Architecture refs:** Part I F5 · Part II (inactivity row) · Part V M5 and D10 ·
  Part VI.1, VI.3, VI.4, VI.5 Example 5, VI.6 · Part XIII privacy inventory ·
  Part XIV.2 validation
- **Evidence:** `eval/m5/` (two simulation studies, seed 20261212)

---

## 0. What M5 is for, and what it is not

F5 asks for one thing: notice that a person who lives alone has been inactive for
**unusually long for them, at this time of week**, and start a check-in. Part II is
blunt that this is the slow path — "Core (slow; hours, not seconds)" — and Part I says
the pitch must present it as "hours, not days", not as instant detection.

M5 is **not** a fall detector, not a medical model, and under D10 not a machine-learning
model at all. It is descriptive statistics over one person's own history, and its whole
value is that it is interpretable and defensible.

Two framing rules follow, and the rest of this document is built on them.

1. **Unavailable data is never evidence of safety.** No history, no coverage, no
   activity anchor and unknown home context all mean *the routine pathway cannot
   answer*. None of them means "she is fine".
2. **The threshold is a description of her habits, not a probability.** See §7.

---

## 1. Why v1 must be replaced

`RoutineModel` v1 is self-consistent and its arithmetic is correct. The problem is the
data contract, and it cannot be fixed by writing tests.

`RoutineObservation(hourOfWeek, inactivityMinutes)` carries **no day identity**. So:

- The model cannot distinguish 100 independent Tuesdays from 100 readings taken inside
  one Tuesday morning. Characterisation test
  `inadequate_oneInactivityEpisodeCanSupplyTheEntireHistory` demonstrates this: 100
  minute-by-minute readings from a single episode are accepted as a full history, and
  the resulting "personal 99th percentile" of 218.01 min describes that one episode.
- `minimumSamples = 100` counts readings. At a one-per-minute cadence a bin receives 60
  readings per week, so the gate opens after about **1.67 weeks**, roughly two Tuesdays,
  while reporting a sample count of 100.
- Those readings are strongly autocorrelated: consecutive readings inside one episode
  differ by one minute by construction. The effective sample size is near 1 per episode,
  not 60.

Separately, `isAtHome != true || !monitoringCoverageAvailable` collapses three
materially different conditions into one `CONTEXT_UNAVAILABLE`, and non-null `Double`
anchors make "never observed" inexpressible, so a caller without a motion anchor must
pass `0.0` and silently disable the safety net forever.

---

## 2. What one observation is

This is the central definition, and getting it right removes most of the other
problems.

### 2.1 Activity anchors and the gap process

An **activity anchor** is a timestamp at which the person was observed to be active:
device motion above the movement gate, or a phone-usage signal (screen on, unlock,
`ACTION_USER_PRESENT`, charging change) per Part IV.3.

For monotonic time *t*, define the **elapsed gap**

```
G(t) = t − (timestamp of the most recent activity anchor at or before t)
```

`G` is undefined if no anchor has been observed since monitoring began, and that case
is handled as missing, never as zero (§4).

Times are monotonic (`SystemClock.elapsedRealtime`) for all durations, per Part VI.7.
Wall-clock time is used only to assign an observation to a local date and hour.

### 2.2 The observation unit: a (bin, local date) occupancy maximum

> **One observation is the largest elapsed gap reached during one hour-of-week bin on
> one local calendar date, when coverage of that hour was adequate.**

Formally, for local date *d* and bin *h* whose day-of-week matches *d*, let *W(d, h)* be
the clock hour on *d* corresponding to *h*. Then

```
y(d, h) = max over t in W(d, h) of G(t)
```

and the observation is the triple `(h, d, y(d, h))`.

**Why this unit, and not "each completed inactivity gap".** Three reasons.

- **It matches the decision.** At evaluation time we hold the *current elapsed gap* and
  ask whether it is unusual. The natural reference is the distribution of *how large the
  elapsed gap usually gets during this hour*, which is exactly what `y` measures.
  Comparing a current elapsed gap against a distribution of *completed* gap lengths
  would compare unlike things.
- **It eliminates censoring.** A gap still running at the end of the hour is not a
  censoring problem, because `y` asks only how big the gap got *within the window*. A
  gap-length distribution would need survival methods to handle gaps still open at the
  observation boundary; this formulation does not.
- **It handles long gaps spanning bins correctly.** A seven-hour night of sleep
  contributes a large `y` to each of the night bins it passes through. That is right: at
  03:00 the elapsed gap genuinely is large, and that is genuinely normal for 03:00.
  Assigning the whole gap to the bin containing its start would instead teach the 23:00
  bin about a seven-hour gap and teach 03:00 nothing.

**One observation per bin per date, by construction.** This is what makes the history
gate countable in days. There is exactly one `y(d, h)` per occupancy, so a count of
accepted observations for bin *h* **is** a count of distinct observation dates.

### 2.3 Episodes versus observations

A single inactivity episode spanning several hours produces several observations — one
per bin it passes through — and that is intended, because each answers a different
question ("how long by 02:00", "how long by 03:00").

What it must never produce is many observations **for the same bin on the same date**.
The occupancy maximum enforces this directly: repeated readings within one hour collapse
into their maximum before anything is stored. The v1 failure mode is structurally
impossible under this definition.

### 2.4 Coverage and acceptance

An occupancy is accepted into history only if all hold:

- the hour has **ended** (no partial occupancies, so no observation can be revised);
- **coverage fraction** `c(d, h) >= c_min`, where `c(d, h)` is the fraction of *W(d, h)*
  during which the service was alive and sensors were delivering. **Provisional
  `c_min = 0.90`**;
- `G` was **defined throughout** the covered part, i.e. an anchor had been seen;
- the occupancy is not **excluded** (§3).

A rejected occupancy is simply absent. It is never replaced by an imputed value: §0
rule 1 forbids inventing a duration, and a fabricated gap would contaminate the very
distribution the threshold rests on.

Coverage is already measurable: the heartbeat mechanism in `ProtectionService` and the
Part VIII.2 watchdog exist to quantify exactly this.

---

## 3. Contamination of the baseline

A routine baseline learned while something was wrong will be wrong, and in the
dangerous direction: an abnormally inactive period raises the threshold and desensitises
the safety net.

Excluded from history:

- **Any occupancy overlapping an open or unresolved incident**, plus a provisional
  **24 h** afterwards. A person recovering from a fall is not exhibiting their routine.
- **Any occupancy inside a user-initiated pause** (Part VI.3 `PAUSED`) or a `DEGRADED`
  period.
- **Any occupancy whose `y` exceeds a hard sanity bound**, provisional **18 h**. Longer
  than that is far more likely a coverage artefact than a habit.
- **Occupancies flagged by the person.** The check-in follow-up question Part XIV.3
  already specifies ("What were you doing?") gives a natural place to mark a period as
  unrepresentative — illness, travel, a visitor staying.

Excluded occupancies are recorded with their reason, so the exclusion rate is itself
observable. A high exclusion rate is a signal about the deployment, not something to
hide.

**Open question for the owner:** travel and time-zone change. If the device's zone
changes, past observations were indexed in a different local time. The proposal is to
store the zone offset with each observation and **exclude** observations whose offset
differs from the current one, rather than attempt to re-index them. This is simple and
safe but discards data on return from travel. Flagged rather than decided.

---

## 4. Explicit missing anchors

Replace the two non-null `Double` anchors with values that can say "unknown".

The current gap becomes the **minimum of the anchors that are known**:

| motion anchor | phone-use anchor | current gap | consequence |
|---|---|---|---|
| known | known | `min(motion, use)` | evaluate normally |
| known | unknown | — | **pathway unavailable** |
| unknown | known | — | **pathway unavailable** |
| unknown | unknown | — | **pathway unavailable** |

Taking the minimum of *known* anchors is retained from v1 and is correct: it encodes the
conjunction "has not moved **and** has not been used" from Example 5, and it is the
conservative direction.

But a **missing** anchor must not be silently dropped from the minimum, because
dropping it would make the gap look longer than it is known to be, which invents
evidence. Nor may it be treated as 0. So any missing anchor makes the pathway
unavailable. Rationale: both anchors are cheap and always available when the service is
healthy, so a missing one indicates a coverage problem, which is the watchdog's business
(F7), not the inactivity rule's.

---

## 5. The status taxonomy

v1's four statuses become a result type that reports **availability** and, when
available, a **finding** — so that the caller can never confuse "cannot tell" with
"fine".

| Status | Meaning | Caller action |
|---|---|---|
| `UNUSUAL_INACTIVITY` | gap strictly exceeds the threshold, all conditions met | request a check-in through the verification gate |
| `WITHIN_ROUTINE` | gap does not exceed the threshold | nothing |
| `AWAY_FROM_HOME` | home context known **false** | nothing. Benign; Example 5 explicitly says no check-in |
| `HOME_CONTEXT_UNKNOWN` | home context `null` | nothing, **and do not treat as safe**. Eligible for a coverage notice if persistent |
| `COVERAGE_UNAVAILABLE` | monitoring coverage inadequate now, or an anchor missing | nothing from this pathway. **Report to the watchdog** so the circle can be told "protection offline" (F7) |
| `INSUFFICIENT_HISTORY` | fewer than the required distinct observation days | nothing. The pathway is honestly not yet armed |

Three changes of substance from v1:

1. **Away, unknown-home and no-coverage are separated.** They mean different things and
   demand different responses. Collapsing them, as v1 does, makes it impossible for the
   caller to tell a benign absence from a broken service.
2. **Coverage loss is reported, not swallowed.** Part VI.3 requires coverage status to be
   kept separate from the incident workflow, and F7 promises families will be told when
   protection is not working. A `COVERAGE_UNAVAILABLE` from M5 feeds the watchdog, not
   the incident machinery.
3. **Availability is reported independently of the history gate.** v1 checks history
   first, so an away-from-home person with no history reports `INSUFFICIENT_HISTORY` and
   the context fact is lost. v2 reports both fields.

`INSUFFICIENT_HISTORY` leaves the threshold **null**. The model must never invent a
learned baseline — the absolute floor alone is not a personal routine and must not be
presented as one.

---

## 6. The estimator, and the cold-start problem

### 6.1 The problem, quantified

Under §2.2, bin *h* gains **one observation per week**. Requiring 100 independent
observations therefore takes **100 weeks**. The competition submission is in May 2027.
Unusable, exactly as you said.

So the estimator must work from roughly a **quarter's data — 13 observations per bin**,
and the only way to get there is to borrow strength across related hours.

### 6.2 Candidates compared

Four estimators of a per-bin upper threshold, all operating on the log scale because
durations are positive and right-skewed. `eval/m5/coldstart_estimator_comparison.py`.

1. **`empirical`** — the v1 estimator: linear-interpolated empirical 0.99 quantile of
   the raw values for that bin.
2. **`robust_perbin`** — `exp(median(log y) + z₀.₉₉ · σ̂_h)`, with
   `σ̂_h = MAD(log y) / 0.6745` from that bin alone.
3. **`robust_pooled_sigma`** — as 2, but σ̂ is **averaged across the bins of a
   category** (e.g. the weekday morning hours). The centre stays per-bin.
4. **`shrunk_pooled`** — as 3, and additionally the centre is shrunk towards the
   category mean by the empirical-Bayes weight
   `w_h = τ̂² / (τ̂² + σ̂²/n_h)`, with `τ̂²` the between-bin variance of the centres
   less the within-bin component.

### 6.3 Results

Simulated from `log y ~ N(μ_b, 0.75)`, `μ_b ~ N(ln 25, 0.35)`, 6 bins per category,
5000 replications, seed 20261212. The metric is the **realised exceedance
probability**: having set threshold *T*, the actual per-observation false-check-in rate
`1 − Φ((ln T − μ_b)/σ)`. We aim at 0.01.

| n (weeks) | estimator | median | p10 | p90 | × target | P(> 3× target) |
|---:|---|---:|---:|---:|---:|---:|
| 13 | `empirical` | 0.0567 | 0.0100 | 0.1680 | **5.67** | 70.8% |
| 13 | `robust_perbin` | 0.0165 | 0.0006 | 0.1195 | 1.65 | 37.5% |
| 13 | `robust_pooled_sigma` | 0.0148 | 0.0028 | 0.0547 | **1.48** | 26.1% |
| 13 | `shrunk_pooled` | 0.0149 | 0.0031 | 0.0508 | 1.49 | 24.6% |
| 52 | `empirical` | 0.0196 | 0.0048 | 0.0522 | 1.96 | 30.7% |
| 52 | `robust_pooled_sigma` | 0.0109 | 0.0047 | 0.0227 | 1.09 | 3.3% |
| 100 | `empirical` | 0.0165 | 0.0053 | 0.0381 | 1.65 | 18.9% |
| 100 | `robust_pooled_sigma` | 0.0105 | 0.0059 | 0.0180 | 1.05 | 0.4% |

Three conclusions, and one of them surprised me.

- **The v1 estimator is biased, not merely noisy.** It systematically undershoots the
  true 0.99 quantile, because a linear-interpolated empirical quantile is bounded above
  by the sample maximum and the maximum of *n* draws sits near the `1 − 1/(n+1)`
  quantile. At 13 weeks it delivers **5.7× the intended false-check-in rate**; even at
  100 weeks it is still 1.65×. This is the quantitative form of audit §4.2.
- **The win comes from pooling the scale, not from shrinking the location.** Pooling σ
  cuts the p90 at 13 weeks from 0.1195 to 0.0547, better than halving it. Adding
  shrinkage of the centre moves the median not at all (1.49 vs 1.48) and the p90 only
  from 0.0547 to 0.0508. The reason is that a median is already well estimated from 13
  points, whereas a *spread* is not — so the scarce quantity is σ, and that is what
  should be borrowed. I expected shrinkage to carry the result; it does not.
- **Even the best estimator is not calibrated at realistic data volumes.** At 13 weeks
  the p90 is 0.0547, so one person in ten gets a threshold delivering five times the
  intended rate.

### 6.4 The failure mode of the robust estimator

Estimators 2–4 **extrapolate** — `exp(centre + z·σ̂)` is not bounded by the sample
maximum, which is the fix for audit §4.2 point 2. The price is sensitivity to the shape
of the tail. `eval/m5/tail_misspecification_check.py` keeps the estimator assuming
lognormal while the data come from heavier and lighter laws.

| n | data law | `empirical` × target | `robust_pooled_sigma` × target |
|---:|---|---:|---:|
| 13 | normal (correct) | 5.79 | **1.48** |
| 13 | Student-t df 3 (heavy) | 5.63 | 4.17 |
| 13 | Laplace (heavy) | 5.65 | 4.75 |
| 13 | uniform (light) | 6.02 | **0.00** |
| 26 | normal (correct) | 3.20 | 1.23 |
| 26 | Student-t df 3 (heavy) | 3.04 | **4.06** |
| 26 | Laplace (heavy) | 3.13 | **4.75** |

**The misspecification error does not shrink with more data** — 4.17× at 13 weeks,
4.06× at 26 for Student-t. It is model bias, not sampling noise. And under a light tail
the estimator becomes so conservative that realised exceedance is **zero**: the safety
net silently never fires, which is the worse direction for a safety system.

This is the decisive argument against ever quoting a probability from this estimator,
and it is why §7 exists.

### 6.5 Proposed estimator

```
threshold(h) = clamp(
    exp( centre(h) + z · sigmaPooled(category(h)) ),
    lower = absoluteFloorMinutes,
    upper = sanityCapMinutes
)
```

- `centre(h) = median(log y)` over accepted observations for bin *h*.
- `sigmaPooled(c) = mean over bins b in category c of ( MAD(log y_b) / 0.6745 )`,
  over bins with at least a minimum number of observations.
- `z` is **provisional at 2.3263** (the normal 0.99 point), explicitly a *tuning
  constant*, not a probability (§7).
- **`absoluteFloorMinutes`** retained from v1, provisional 60. A hard lower bound so a
  very regular person is not checked on after 21 minutes.
- **`sanityCapMinutes`**, new, provisional 480 (8 h). An upper bound so that a
  contaminated or heavy-tailed estimate cannot quietly disable the safety net. §6.4
  shows this is a real failure mode, not a hypothetical one.
- **Category** proposal: day-type × part-of-day, i.e. {weekday, weekend} ×
  {night 00–06, morning 06–12, afternoon 12–18, evening 18–24} = 8 categories of 12 and
  24 bins. Provisional, and it embeds an assumption that adjacent hours within a
  part-of-day resemble each other. That assumption is testable once real data exist and
  must be tested.
- **History gate:** a minimum number of **distinct observation days** for the bin, and a
  minimum total for its category. **Provisional 13 bin-days and 60 category-days**,
  chosen as about one quarter from §6.3 — not as a calibrated figure.

### 6.6 Comparison with the current cadence

| | v1 | v2 |
|---|---|---|
| counted unit | readings | distinct observation days |
| gate reached after | ~1.67 weeks of minute readings | 13 weeks |
| effective independent observations at the gate | ~2 | 13 |
| estimator | empirical P99 on raw values | robust log-scale, pooled σ |
| can exceed the longest gap seen | no | yes |
| realised rate at the gate (assumed model) | 5.7× target | 1.48× target |

v2 is **slower to arm and more honest about it**, which is the right trade for a safety
net whose own specification calls it slow.

---

## 7. What may and may not be claimed

**Must not be said**, in the pitch, the submission, the UI or a commit message:

- that the threshold gives a 1% false-alarm probability, or any probability;
- that it is a "99th percentile" in any calibrated sense;
- any sensitivity or false-alarm figure for the inactivity pathway that was not measured
  in trials.

§6.3 and §6.4 are the reasons. The realised rate is 1.5–6× the nominal depending on
estimator and sample size, and under tail misspecification the error is structural and
does not shrink with data. `z` is a tuning constant.

**May be said:**

- "longer than this person's usual range for this time of week";
- the measured check-in rate from household trials, with its Wilson interval, per
  Part XIV.4;
- the detection-time bound the configuration implies.

**UI copy** must follow DESIGN.md §3.6 and stay in plain warm language — "Your phone
hasn't moved for a while. Are you OK?" — never a statistic. DESIGN.md's ban list
forbids engineering readouts on user screens anyway.

---

## 8. Proposed data contract

**Presented for approval, not implemented.** Types only; no behaviour decided here.

```kotlin
/** One accepted (bin, local date) occupancy maximum. See spec section 2.2. */
data class RoutineObservation(
    val hourOfWeek: Int,            // 0..167, Monday 00:00 = 0
    val localDate: LocalDate,       // the day identity v1 lacked
    val zoneOffsetSeconds: Int,     // so a zone change is detectable (section 3)
    val maxGapMinutes: Double,      // y(d, h)
    val coverageFraction: Double    // 0.0..1.0, the c(d, h) that admitted it
)

/** "Unknown" is representable. See spec section 4. */
data class ActivityAnchors(
    val minutesSinceMotion: Double?,
    val minutesSincePhoneUse: Double?
)

enum class RoutineStatus {
    UNUSUAL_INACTIVITY, WITHIN_ROUTINE,
    AWAY_FROM_HOME, HOME_CONTEXT_UNKNOWN,
    COVERAGE_UNAVAILABLE, INSUFFICIENT_HISTORY
}

data class RoutineResult(
    val hourOfWeek: Int,
    val status: RoutineStatus,
    val currentGapMinutes: Double?,          // null when an anchor is missing
    val distinctObservationDays: Int,        // NOT a count of readings
    val categoryObservationDays: Int,
    val centreMinutes: Double?,              // exp(centre), for the developer screen
    val pooledSigmaLog: Double?,
    val effectiveThresholdMinutes: Double?,  // null unless armed
    val thresholdWasClamped: ClampReason?    // FLOOR, CAP or null
) {
    val isArmed: Boolean get() = effectiveThresholdMinutes != null
    /** Nothing may read an unavailable result as reassurance. Spec section 0 rule 1. */
    val impliesSafety: Boolean get() = false
}
```

Storage, per decision 0005: on-device only, in the `:data` module's Room database.
Bounded by construction — one row per (bin, date) — and additionally capped by a
provisional retention of the most recent 26 observations per bin, so history is
bounded and adapts if habits change.

---

## 9. Integration, when we get there

Not part of this proposal, and deliberately after it:

- M5 requests a check-in **only through `VerificationGate`**, never directly.
- One continuous inactivity episode must produce **at most one** check-in. A re-arm
  rule is needed, and it must not extend an existing deadline.
- `COVERAGE_UNAVAILABLE` routes to the watchdog, not the incident path.
- Open question already flagged in CLAUDE.md: whether M5 contributes a `ROUTINE`
  log-likelihood ratio into fusion **as well as** an override. Doing both risks
  double-counting routine inactivity against post-impact immobility, which measure
  overlapping things. Recommendation: **override only, no LLR**, so `EvidenceGroup.ROUTINE`
  stays unused and its invented τ = 300 s / κ = 0.30 are removed rather than left
  looking authoritative.

---

## 10. Provisional parameters, collected

Every one of these is a development value. None is measured.

| Parameter | Provisional | Fixed by |
|---|---:|---|
| `c_min` coverage fraction | 0.90 | E1 coverage data |
| sanity bound on `y` | 18 h | real routine data |
| post-incident exclusion | 24 h | user research |
| `z` | 2.3263 | Part VI.6 step 3 on validation data |
| `absoluteFloorMinutes` | 60 | user research on burden |
| `sanityCapMinutes` | 480 | trials |
| category definition | day-type × part-of-day | testable on real data |
| bin history gate | 13 observation days | §6.3 |
| category history gate | 60 observation days | §6.3 |
| retention per bin | 26 observations | trials |

---

## 11. Open questions for Aanya

1. **Time-zone change** (§3): exclude mismatched observations, or attempt re-indexing?
   Proposal: exclude.
2. **Does M5 feed fusion at all** (§9), or act only as an independent override?
   Proposal: override only.
3. **Category definition** (§6.5): is day-type × part-of-day the right borrowing
   structure, or should weekdays pool more aggressively?
4. **Is a 13-week arming delay acceptable** for the competition timeline, given that the
   pathway honestly reports itself unarmed until then? An onboarding interview asking
   about usual routine could seed a provisional baseline, but that is self-reported data
   and would need to be labelled as such and never mixed into the measured history.
