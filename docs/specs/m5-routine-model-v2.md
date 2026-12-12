# M5 routine model — revised specification (v2, revision 3)

- **Date:** 12 December 2026
- **Status:** **DIRECTION APPROVED for future shadow-mode implementation.
  AUTOMATIC ARMING IS NOT APPROVED.** Not implemented; `RoutineModel.kt` is untouched.
- **Revision 3** records Aanya's independent review decisions and her mathematical
  corrections A–D. Four claims of revision 2 are **corrected**, two of them
  substantively: the rank-resolution argument was imprecise, and the floor-dominance
  claim was wrong. One correction (D) **reverses** revision 2's conclusion about the
  threshold cap, in the cap's favour.
- **Revision 2** incorporated Aanya's review of revision 1. Items 1, 2 and 8 of that
  review are approved decisions and are recorded as such. Items 3, 4, 5, 6 and 7 asked
  for additional mathematical work; that work was done and **three of its findings
  changed this document**, including one that retracts a claim revision 1 made.
- **Supersedes:** revision 1, and the v1 arithmetic in `RoutineModel.kt`
- **Architecture refs:** Part I F5, F7 · Part II · Part V M5, D10 · Part VI.1, VI.3,
  VI.4, VI.5 Example 5, VI.6, VI.7 · Part XIII privacy inventory · Part XIV.1, XIV.2,
  XIV.4
- **Evidence:** `eval/m5/`, five simulation studies, all seed 20261212

## What changed in revision 2

| Change | Driven by |
|---|---|
| The claim that the observation definition "eliminates censoring" is **retracted and corrected**. It removes one bias and leaves two others. | review item 4 |
| Within-episode dependence quantified. An overnight category's 91 nominal observations carry the information of about **18**. Pooling must run across days, not adjacent hours. | review item 4 |
| Category structure selected on evidence from six pre-registered candidates: **hour-of-day**. | review item 3 |
| The absolute threshold cap is **reframed and demoted**. It binds 0.2–5.6% of the time and moves nothing measurable. Revision 1's claim that it rescues the light-tail failure was **wrong**. | review item 6 |
| New: with 13 observations the finest resolvable exceedance rate is **7.1%**, so a 1% threshold is extrapolation. | review item 6 |
| New: for ordinary daytime hours the **60-minute floor already sits near the 88th percentile**, so the floor, not the personal statistics, sets the threshold. | fell out of item 6 |
| Three operational stages replace a single arming gate. | review item 5 |
| §7 rewritten as five distinct quantities that must never be conflated. | review item 7 |
| Home time zone, monotonic durations, reboot and DST handling specified. | review item 1, approved |
| M5 is override-only; `EvidenceGroup.ROUTINE` to be removed, with the impact audited. | review item 2, approved |
| §12 added: characterisation-test lifecycle. | review item 8, approved |

## What changed in revision 3

| Change | Driven by |
|---|---|
| §6.4 rewritten. `1/(n+1)` is a **marginal predictive probability**, not an information-theoretic resolution limit. Three distinct quantities now separated, and the distribution-free tolerance result added: **299** observations are needed for the sample maximum to cover 99% of the population with 95% confidence; at n = 13 that confidence is **12.25%**. | correction A |
| §2.4 qualified. The 5× effective-sample-size reduction is **specific to this process and estimator** and must not be hard-coded. Separate days may also be dependent; empirical work must use chronological or clustered resampling. | correction B |
| §2.2 made precise: **half-open** bin intervals, anchors exactly on a boundary, and the **left-hand limit** of the gap immediately before an activity reset. | correction B |
| §6.6 **corrected**. Revision 2's claim that the floor dominates ordinary daytime personalisation was **wrong**: at the nominal z the raw threshold is **143.1 min** and the floor does not bind. The floor binds only in a narrower combination, now stated. | correction C |
| §6.5 **conclusion reversed**. "Identical on every metric" was wrong. Paired verification shows the cap changes 0.2–5.6% of thresholds, and where it binds it removes a **median 93–193 min** of delay, up to **2781 min**, for at most **0.0017** added exceedance. The cap is rarely active and highly consequential when active. | correction D |
| Coverage bias is **bidirectional**: a missed activity reset inflates the inferred gap even after monitoring resumes, so 90% coverage does **not** bound the error. Anchors are invalidated across unobserved intervals. | engineering corrections |
| Zero-valued durations, zero MAD, and under-populated scale categories now have defined behaviour. | engineering corrections |
| Stage, home availability, anchor availability and coverage represented **separately**, so simultaneous conditions cannot mask a coverage fault. | engineering corrections |
| Time zone stored as a **zone identifier plus configuration version**, not a UTC offset. | §11 decision 5 |
| Zero shadow-mode check-ins is **not** evidence of a dead detector. Injected labelled scenarios are required. | engineering corrections |
| On-device routine data excluded from cloud backup **and device transfer**, implemented now. | engineering corrections |
| §9.1 corrected: removing only the configuration mapping **compiles and fails at runtime**. | engineering corrections |
| No automatic multimodality detection. | §11 decision 6 |

---

## 0. What M5 is for, and what it is not

F5 asks for one thing: notice that a person who lives alone has been inactive for
**unusually long for them, at this time of week**, and start a check-in. Part II calls
this the slow path — "Core (slow; hours, not seconds)" — and Part I says the pitch must
present it as "hours, not days", never as instant detection.

M5 is **not** a fall detector, not a medical model, and under D10 not a machine-learning
model. It is descriptive statistics over one person's own history, and its value is that
it is interpretable and defensible.

Three framing rules, which the rest of this document is built on.

1. **Unavailable data is never evidence of safety.** No history, no coverage, no
   activity anchor, unknown home context: each means *the routine pathway cannot
   answer*. None means "she is fine".
2. **The threshold describes her habits. It is not a probability.** §7.
3. **M5 never alerts anybody.** It can request a check-in through the verification gate
   and nothing else. §9.

---

## 1. Why v1 must be replaced

`RoutineModel` v1 is self-consistent and its arithmetic is correct. The data contract is
the problem, and no amount of testing fixes it.

`RoutineObservation(hourOfWeek, inactivityMinutes)` carries **no day identity**, so:

- The model cannot distinguish 100 independent Tuesdays from 100 readings taken inside
  one Tuesday morning. Characterisation test
  `inadequate_oneInactivityEpisodeCanSupplyTheEntireHistory` shows 100 minute-by-minute
  readings from one episode accepted as a full history, yielding a "personal 99th
  percentile" of 218.01 min that describes that single episode.
- `minimumSamples = 100` counts readings. At one reading per minute a bin receives 60
  per week, so the gate opens after about **1.67 weeks** while reporting a sample count
  of 100.
- Consecutive readings inside an episode differ by one minute by construction. The
  effective sample size is near one per episode.

Separately, `isAtHome != true || !monitoringCoverageAvailable` collapses three different
conditions into one status, and non-null `Double` anchors make "never observed"
inexpressible, so a caller without a motion anchor must pass `0.0` and silently disable
the safety net for ever.

---

## 2. What one observation is

### 2.1 Activity anchors and the gap process

An **activity anchor** is a timestamp at which the person was observed active: device
motion above the movement gate, or a phone-usage signal (screen on, unlock,
`ACTION_USER_PRESENT`, charging change) per Part IV.3.

For monotonic time *t*,

```
G(t) = t − (timestamp of the most recent activity anchor at or before t)
```

`G` is **undefined** if no anchor has been seen since monitoring began. That case is
missing, never zero (§4).

### 2.2 The observation unit

> **One observation is the largest elapsed gap reached during one hour-of-week bin on
> one local date, accepted only when coverage of that hour was adequate.**

For local date *d* and bin *h* whose day-of-week matches *d*, let *W(d, h)* be the
**half-open** clock hour `[start, end)` on *d* corresponding to *h*. Then

```
y(d, h) = sup over t in [start, end) of G(t)
```

and the observation is `(h, d, y(d, h))`.

**Boundary precision (correction B).** Three details that a naive implementation gets
wrong.

- **Half-open intervals.** `[start, end)` so that consecutive bins partition the day and
  an instant belongs to exactly one bin. The hour "10:00" means `[10:00, 11:00)`.
- **An anchor exactly on a boundary** belongs to the later bin, consistent with
  half-open. An anchor at exactly 11:00:00.000 resets the gap for bin 11, not bin 10.
- **Supremum, not maximum, and the left-hand limit.** `G` drops to zero at an activity
  anchor, so immediately *before* an anchor at time *a* the gap approaches
  `a − previousAnchor`, and that value is a supremum **not attained** within the
  interval. A sampled series can therefore miss the largest gap in the bin entirely.
  Implementation: when an anchor arrives, compute the completed gap
  `a − previousAnchor` and offer it as a candidate `y` for whichever bin contains the
  instant immediately before *a*, in addition to the sampled maxima. Without this, every
  bin that ends in a reset under-reports.

**Why this unit rather than "each completed inactivity gap".**

- **It matches the decision.** At evaluation we hold the *current elapsed gap* and ask
  whether it is unusual. The natural reference is how large the elapsed gap usually gets
  during this hour. Comparing a current elapsed gap against a distribution of
  *completed* gap lengths would compare unlike quantities.
- **It handles gaps spanning bins correctly.** A seven-hour night contributes a large
  value to each night bin it crosses, which is right: at 03:00 the elapsed gap genuinely
  is large, and genuinely normal for 03:00. Assigning a whole gap to the bin containing
  its start would teach the 23:00 bin about seven hours and teach 03:00 nothing.
- **One observation per bin per date, by construction.** Repeated readings within an
  hour collapse into their maximum before storage, so v1's failure mode is structurally
  impossible, and a count of accepted observations for a bin **is** a count of distinct
  dates.

### 2.3 Censoring — revision 1's claim was too strong

Revision 1 said this definition "eliminates censoring". **That was wrong, and the
reviewer was right to challenge it.** Corrected statement:

The definition removes **one** bias, and leaves **two**.

- **Removed: incomplete episode duration.** A gap still running at the hour's end is not
  a censoring problem, because `y` asks only how large the gap became *within the
  window*. No survival method is needed for that.
- **Remaining: coverage-induced error, in BOTH directions, and NOT bounded by
  `c_min`.** Revision 2 described this as a downward truncation bounded by the coverage
  requirement. That was too kind, and the reviewer is right to reject it.
  - *Downward:* if the service dies mid-hour the observed supremum is taken over the
    covered part only, under-reporting the hour's true supremum. An accepted hour at
    exactly `c_min = 0.90` can still miss the last 10% of its window, which is
    disproportionately where `G` is largest.
  - *Upward, and unbounded:* if an **activity reset is missed** during an unobserved
    interval, then after monitoring resumes the gap is computed from a stale anchor and
    the inferred duration is inflated by the whole unobserved span. A person who got up,
    moved about and sat down again while the service was dead looks, on resumption, as
    though she never moved. **No coverage fraction bounds this**, because the error
    depends on what happened while nothing was watching, not on how much of the hour was
    watched.
  - Consequence: **activity anchors are invalidated across unobserved intervals.** After
    any coverage gap, `G` is undefined until the first anchor observed *after* the gap,
    and the containing hour is excluded. A pre-gap anchor may only be carried across if
    its continued validity can be positively established, which in the current design it
    cannot be. Treating a stale anchor as live is the one failure mode here that
    manufactures evidence of inactivity.
- **Remaining: selective exclusion.** Occupancies are dropped for coverage loss, for
  overlapping an incident, and for exceeding a sanity bound (§3). None of those is
  missing at random. Coverage loss correlates with the phone being idle and
  uncharged — which correlates with inactivity — so exclusion plausibly removes
  *long-gap* hours preferentially, biasing the learned baseline **downward** and making
  the pathway more trigger-happy than its nominal setting.

**Mitigations, all provisional.** Record `coverageFraction` with every observation so the
bias is measurable rather than invisible. Record every exclusion with its reason, so the
exclusion rate and its correlation with time-of-day can be inspected. Treat a high or
time-correlated exclusion rate as a finding about the deployment. Do **not** impute.

This is an honest limitation and belongs in the submission's limitations section, not
only in this file.

### 2.4 Episodes, and how much independence we really have

A single episode spanning several hours produces one observation per bin it crosses,
which is intended. What it must never produce is several observations for the *same* bin
on the *same* date, and the occupancy maximum prevents that.

But the observations it produces in *different* bins are **not independent**, and the
dependence is far stronger than "correlated". For an hour lying entirely inside an
episode that began at *S*, the maximum is attained at the hour's end, so

```
y_k = (end of hour k) − S
```

Across nights, `(end of hour k)` is a constant. So `y_k` varies only through *S*, and for
two fully covered bins the correlation is **1**. The hourly observations from one night
are a near-deterministic affine function of a single quantity: when activity last
stopped.

`eval/m5/episode_dependence_ess.py` measures this by comparing two generating processes
with identical per-bin marginals that differ only in dependence.

Measured within-night correlations: bins 2–3 **+1.0000**, bins 3–4 **+0.9976**, bins 1–5
**+0.9774**, bins 0–6 **+0.9344**.

Effective independent observations backing a scale estimate pooled over 7 night bins:

| nights | nominal observations | effective | overstatement |
|---:|---:|---:|---:|
| 13 | 91 | **18.1** | 5.0× |
| 26 | 182 | **37.2** | 4.9× |
| 52 | 364 | **69.8** | 5.2× |

Daytime hours, where each bin is served by its own short episode, show the full
benefit — 91 nominal behaving as 121 — confirming that the loss is caused by episode
sharing and not by the estimator.

**This drives the category choice in §6.3:** pooling must borrow across **days**, where
episodes are separate, not across **adjacent hours**, where they are shared.

**Three qualifications (correction B), all binding.**

1. **The 5× figure is specific to this simulated process and this estimator, and must
   not be implemented as a hard-coded correction.** It depends on the assumed sleep
   timing distribution, the number of bins pooled and the MAD-based scale estimator. Use
   it as the *reason* to prefer across-day pooling, not as a divisor in code.
2. **Separate dates are not automatically independent either.** Consecutive nights share
   habits, illness, visitors and weather. Empirical evaluation must therefore use
   **chronological or appropriately clustered resampling** — blocked by week, or by
   contiguous stretch — rather than assuming distinct dates are exchangeable. Treating
   dates as independent would repeat v1's error one level up.
3. The affine identity holds for hours **fully contained** in an episode with fixed end
   times and non-zero start variance. The hours in which the person settles or wakes are
   governed by both *S* and *W*, which is why the measured reduction is 5× rather than
   the 7× that total dependence would give.

---

## 3. Time, time zones and contamination

**Approved, review item 1.**

- **A configured home time zone**, set at onboarding, assigns observations to local
  dates and hour-of-week bins. The device's current zone is **not** used for indexing.
- **Monotonic time** (`SystemClock.elapsedRealtime`, per Part VI.7) measures every
  elapsed duration. Wall-clock time is used only for indexing.
- **Historical observations are never silently reinterpreted.** **Revision 3 (§11
  decision 5): a UTC offset is not sufficient and must not be what is stored.** `+04:00`
  is shared by several zones, and an offset cannot distinguish a change of zone from an
  ordinary daylight-saving transition within one zone — the two are indistinguishable from
  the offset alone, which is precisely the discrimination this rule depends on. Each
  observation therefore stores the **IANA zone identifier** (`Asia/Dubai`) **and a home-zone
  configuration version** that increments whenever the configured zone changes.
  Observations are grouped by configuration epoch; those from an earlier epoch are
  **retained and marked**, and excluded from categories computed under the current one,
  rather than re-indexed or deleted.
- **Reboot.** Monotonic time resets, so `G` is undefined until the first anchor after
  boot. The hour containing a reboot has incomplete coverage and is excluded. Protection
  resumes per the Part VIII.2 truthful tap-to-resume flow.
- **Wall-clock adjustment.** Affects indexing only. An hour during which the wall clock
  jumped by more than a provisional 60 s is excluded, because its local-date assignment
  is ambiguous.
- **Daylight saving.** The UAE does not observe DST, so the first market is unaffected,
  but the model must not assume that. Under a configured home zone with DST: a spring
  transition leaves a bin with no occupancy that day — simply absent, not an error — and
  an autumn transition gives a bin two occupancies on one date, of which the **first** is
  kept, so "one observation per bin per date" holds. Both transitions are additionally
  **excluded**, because a 23- or 25-hour day is not a representative day.
- **Missing anchors:** §4.

**Contamination excluded from history**, all windows provisional:

- any occupancy overlapping an open or unresolved incident, plus **24 h** afterwards;
- any occupancy inside a user pause or a `DEGRADED` period;
- any occupancy whose `y` exceeds a hard sanity bound of **18 h**, far likelier a
  coverage artefact than a habit;
- occupancies the person flags as unrepresentative, via the Part XIV.3 follow-up question
  "What were you doing?" — illness, travel, a visitor staying.

Every exclusion is stored with its reason (§2.3).

---

## 4. Explicit missing anchors

Anchors become nullable. The current gap is the **minimum of the anchors that are
known**:

| motion | phone use | current gap | consequence |
|---|---|---|---|
| known | known | `min(motion, use)` | evaluate normally |
| known | unknown | — | **pathway unavailable** |
| unknown | known | — | **pathway unavailable** |
| unknown | unknown | — | **pathway unavailable** |

**Revision 3: both anchors are required, consistently.** Revision 2's table already
made every partial case unavailable, but the prose above it described "the minimum of the
anchors that are known", which reads as though a partial case could proceed. It cannot.
**The routine pathway requires both anchors. If either is missing, the pathway is
unavailable and no threshold comparison is performed.** The minimum is taken only when
both are present.

Taking the minimum when both are present is retained from v1 and is right: it encodes the
conjunction "has not moved **and** has not been used" from Example 5, and is the
conservative direction.

A **missing** anchor must not be dropped from the minimum, because dropping it would make
the gap appear longer than it is known to be, which invents evidence. Nor may it be read
as 0. Both anchors are cheap and available whenever the service is healthy, so a missing
one indicates a coverage problem — the watchdog's business under F7, not the inactivity
rule's.

### 4.1 Zero-valued durations and the logarithm

**Revision 3 (engineering correction).** The estimator works on `log y`, and `y = 0` has
no logarithm, so the boundary needs defining rather than discovering.

`y = 0` arises legitimately: a bin in which an activity anchor occurs at or immediately
after the bin's start, so the supremum of the gap over that bin is zero or within the
sampling resolution of it. This is common for an active person in a busy hour.

Rules:

- **Durations are stored unmodified**, including zero. The store is a record of what
  happened, not of what is convenient to transform.
- **A floor is applied at the transform, not at storage:**
  `log(max(y, epsilonMinutes))` with `epsilonMinutes` **provisional 0.5**, half the
  one-minute sampling resolution. This is a numerical guard, not a modelling claim.
- **The guard must not be allowed to drive the scale estimate.** A bin in which many
  observations are at the floor has a MAD dominated by clamped values. If more than a
  provisional **20%** of a bin's observations are at the floor, the bin's scale estimate
  is **not contributed** to its pooled category, though its centre is still used. §6.3
  defines what happens when too few bins remain.
- **Negative durations are impossible and are a defect, not data.** `G` is a difference of
  monotonic timestamps, so a negative value means a clock fault or an ordering bug. It is
  rejected and logged, never clamped to zero.

---

## 5. Statuses and the three operational stages

### 5.1 Status taxonomy

| Status | Meaning | Caller action |
|---|---|---|
| `UNUSUAL_INACTIVITY` | gap strictly exceeds threshold, all conditions met | request a check-in **through the verification gate** |
| `WITHIN_ROUTINE` | gap does not exceed threshold | nothing |
| `AWAY_FROM_HOME` | home context known **false** | nothing. Benign; Example 5 says no check-in |
| `HOME_CONTEXT_UNKNOWN` | home context `null` | nothing, **and not treated as safe**. Eligible for a coverage notice if persistent |
| `COVERAGE_UNAVAILABLE` | coverage inadequate, or an anchor missing | nothing from this pathway. **Report to the watchdog** so the circle can be told "protection offline" (F7) |
| `INSUFFICIENT_HISTORY` | below the maturity requirement | nothing. The pathway is honestly not armed |

Three substantive changes from v1: away / unknown-home / no-coverage are **separated**;
coverage loss is **reported** rather than swallowed, per Part VI.3's requirement to keep
coverage status apart from the incident workflow; and availability is reported
**independently of** the history gate, so an away-from-home person with no history no
longer loses the context fact.

**Revision 3: a single status is not enough (engineering correction).** `RoutineStatus`
is one value, so when several conditions hold at once only one can be reported, and the
precedence order decides which. That is how a **physical monitoring fault gets masked by a
statistical one**: a person whose service has been dead for a day, in a bin that also
lacks history, would report `INSUFFICIENT_HISTORY` and the coverage fault would never
surface.

Therefore **stage, home-context availability, anchor availability and monitoring coverage
are represented as separate fields**, each independently readable, and `status` is a
derived summary for display only. §8's `RoutineResult` carries all four. The watchdog
reads the coverage field directly and never infers coverage from `status`.

**This also distinguishes three things that revision 2 blurred:** physical monitoring loss
(the service was not running, or sensors were not delivering); a missing activity anchor
(the service is running but has no reference point); and missing routine history (both are
fine, there is simply not enough past data). The first is a fault to report, the second a
fault to report, the third an ordinary and expected state of a young installation. Only
the first two concern the watchdog.

`INSUFFICIENT_HISTORY` leaves the threshold **null**. The model must never invent a
learned baseline, and the absolute floor alone is not a personal routine and must not be
presented as one.

### 5.2 Three operational stages

**Approved, review item 5.** M5 has its own statistical maturity requirement. It
**must not** gate any other pathway: impact, voice, alarm and the manual request are
unaffected by M5's stage and work from first run.

| Stage | Behaviour | Leaves the stage when |
|---|---|---|
| **1. Insufficient history** | Routine detection unavailable. Status `INSUFFICIENT_HISTORY`. Observations are collected. | the bin and its category meet their observation-day requirements |
| **2. Shadow** | Thresholds computed and every would-be check-in **logged locally with its evidence, but never initiated**. The person experiences nothing. | the eligibility criteria below are met |
| **3. Armed** | Routine inactivity may request a check-in through the verification gate. | — |

**Shadow mode is the mechanism that makes the cold start honest.** It also detects the
failure §6.5 describes, where a threshold overshoots the distribution entirely and the
pathway would never fire: in shadow that shows up as zero would-be check-ins over many
weeks, which is observable before a user is ever affected.

**Revision 3: no eligibility thresholds are invented, and automatic arming is not
approved** (§11 decisions 4 and 6). The criteria below are **named, not valued**. Each
numeric value is to come from trial data. Until then **arming is a manual, explicit
decision**, and the implementation ships with automatic promotion from shadow to armed
**disabled**.

Criteria to be measured, each with its threshold left unset: minimum shadow duration;
would-be check-in rate against the burden budget users state in interviews; exclusion
rate, since §2.3's bias grows with it; and coverage quality over the shadow period.

**A zero would-be check-in rate is NOT evidence of a dead detector.** Revision 2 said it
was, and that was wrong: a person with a genuinely regular routine should produce zero
would-be check-ins, and that is the pathway working, not failing. Distinguishing "nothing
to detect" from "cannot detect" requires **independently labelled injected inactivity
scenarios** — the Part XIV.2 replay with an injected gap — run against the same history.
Shadow mode measures *burden*; injected replay measures *capability*. Neither substitutes
for the other, and no arming decision should rest on the burden figure alone.

**Synthetic demonstration is permitted independently of deployment eligibility**
(§11 decision 4). A clearly labelled synthetic history may drive a demo at any time; it
confers nothing on a real installation's stage.

Per-bin staging is permitted: a bin may be armed while another is still in shadow.

Explicitly ruled out: **inventing a learned baseline to escape the cold start**, and
**reducing the sample requirement to fit the competition timeline**. The demonstration
may use clearly labelled synthetic history, which is exactly what Part XIV.2 already
specifies for this pathway — "Replay of logged activity with an injected gap".

---

## 6. The estimator

### 6.1 Form

```
threshold(h) = clamp(
    exp( centre(h) + z · sigmaPooled(category(h)) ),
    lower = absoluteFloorMinutes,
    upper = sanityCapMinutes
)
```

- `centre(h) = median(log y)` over accepted observations for bin *h*. Per-bin always.
- `sigmaPooled(c) = mean over bins b in c of ( MAD(log y_b) / 0.6745 )`.
- `z` **provisional 2.3263**, a *tuning constant*, not a quantile of anything verified
  (§7).
- `absoluteFloorMinutes` provisional 60. See §6.6 — it matters more than expected.
- `sanityCapMinutes` provisional 480. See §6.5 — it matters less than expected.

Log scale throughout, because durations are positive and right-skewed.

### 6.2 Why pool the scale and not the location

`eval/m5/coldstart_estimator_comparison.py`, 5000 replications. Realised exceedance
probability against a 0.01 target:

| n (weeks) | estimator | median | p10 | p90 | × target | P(> 3× target) |
|---:|---|---:|---:|---:|---:|---:|
| 13 | `empirical` (v1) | 0.0567 | 0.0100 | 0.1680 | **5.67** | 70.8% |
| 13 | `robust_perbin` | 0.0165 | 0.0006 | 0.1195 | 1.65 | 37.5% |
| 13 | `robust_pooled_sigma` | 0.0148 | 0.0028 | 0.0547 | **1.48** | 26.1% |
| 13 | `shrunk_pooled` | 0.0149 | 0.0031 | 0.0508 | 1.49 | 24.6% |
| 52 | `empirical` (v1) | 0.0196 | 0.0048 | 0.0522 | 1.96 | 30.7% |
| 52 | `robust_pooled_sigma` | 0.0109 | 0.0047 | 0.0227 | 1.09 | 3.3% |
| 100 | `empirical` (v1) | 0.0165 | 0.0053 | 0.0381 | 1.65 | 18.9% |
| 100 | `robust_pooled_sigma` | 0.0105 | 0.0059 | 0.0180 | 1.05 | 0.4% |

- **v1's estimator is biased, not merely noisy.** A linear-interpolated empirical
  quantile is bounded above by the sample maximum, and the maximum of *n* draws sits near
  the `1 − 1/(n+1)` quantile. At 13 weeks it delivers **5.7×** the intended rate; at 100
  weeks, still 1.65×.
- **Pooling the scale is the win; shrinking the location is not.** Pooling σ cuts the p90
  at 13 weeks from 0.1195 to 0.0547. Empirical-Bayes shrinkage of the centre on top moves
  the median not at all and the p90 only to 0.0508. A median is well estimated from 13
  points; a spread is not. Shrinkage is therefore **optional**, and is not in the
  proposed form.

### 6.3 Category structure — six pre-registered candidates

**Review item 3.** Candidates fixed before running; all reported.
`eval/m5/category_structure_comparison.py`, data generated from an **episode process** so
§2.4's dependence is present, three household schedules, n = 13 weeks.

Prediction recorded before running, from §2.4: hour-of-day and day-type × hour should beat
part-of-day structures, because they pool across days (separate episodes) rather than
across adjacent hours (shared episodes).

| structure | cats | uae_sat_sun × tgt | household_fri_sat × tgt | no_weekly_pattern × tgt | p90 (uae) | scale bias |
|---|---:|---:|---:|---:|---:|---:|
| C1 per bin | 168 | 1.15 | 1.14 | 1.19 | 0.1195 | −0.165 |
| **C2 hour-of-day** | **24** | **1.08** | **1.08** | **1.08** | **0.0577** | −0.152 |
| C3 day-type × hour | 48 | 1.06 | 1.08 | 1.08 | 0.0619 | −0.165 |
| C4 day-type × part-of-day | 8 | 1.16 | 1.18 | 1.14 | 0.0646 | −0.144 |
| C5 part-of-day | 4 | 1.19 | 1.18 | 1.12 | 0.0563 | −0.133 |
| C6 global | 1 | 2.34 | 2.32 | 2.30 | 0.1004 | +0.125 |

**Proposal: C2, hour-of-day, 24 categories.** Reasons, in order of weight.

1. **Best or tied-best in all three scenarios**, and the most stable across them
   (1.08 everywhere).
2. **It needs no weekend definition, so it cannot be misspecified.** This matters for the
   instruction not to assume every household shares a schedule. C3 is statistically
   equal — 1.06 when the weekend assumption is right — but needs an assumption that can
   be wrong.
3. **Its nominal sample count is real.** Pooling one hour across 7 days draws on 7
   separate episodes, so §2.4's 5× discount does not apply. C4 and C5 pool adjacent hours
   and do attract it.
4. **Interpretable to a family and a judge**: "how long are her gaps usually around 10 in
   the morning".

**Honest qualifications.** C4 and C5 reach a comparable p90 (0.056–0.065) with far fewer
categories, so the advantage is real but modest, not dramatic. C1 is fine on median and
bad on p90, which is the variance the pooling exists to remove. C6 is clearly worst and
is the only structure with *positive* scale bias, because it mixes low-dispersion night
hours with high-dispersion evening hours — the bias-variance trade made visible.

**The misspecified-weekend scenario barely moves any row.** That is because only the
*scale* is pooled while the centre stays per-bin, so a wrong weekend mis-pools σ without
touching the location. This insensitivity is a genuine robustness property of the
pool-scale-only design, and an additional argument for C2.

**Degenerate cases, defined rather than discovered (revision 3).**

- **MAD is zero.** It happens whenever more than half a bin's observations share a value,
  which with 13 observations and minute resolution is entirely possible for a regular
  person — and is also what a stuck sensor produces. The bin's scale estimate is
  **undefined and is not contributed** to its pooled category. It is *not* replaced by a
  small constant, which would manufacture a confident narrow threshold from degenerate
  data. The bin still contributes its centre.
- **A pooled category has too few valid per-bin scale estimates.** After excluding zero-MAD
  bins and floor-dominated bins (§4.1), a category may be left with too little to pool.
  If fewer than a provisional **half** of a category's bins supply a valid scale estimate,
  **the whole category has no pooled scale**, every bin in it stays at
  `INSUFFICIENT_HISTORY`, and `effectiveThresholdMinutes` is null. The fallback is **not**
  to borrow from a wider category, because that reintroduces the global-pooling bias
  §6.3's table measures as the worst of the six.
- **Both cases are reported, not silently absorbed.** `RoutineResult` carries the count of
  bins contributing to the pooled scale, so a developer screen can show that a category is
  thin and why.

**Bias to fix.** Every fine structure shows a scale bias near −0.15. That is the
small-sample downward bias of MAD at n = 13, and it explains why the best median is 1.08×
rather than 1.00×. A finite-sample MAD correction is a cheap refinement and should be
applied; it is not in the proposed form yet because the correction factor should be
chosen for the final n, not for 13.

### 6.4 What a small sample can and cannot tell us about the tail

**Corrected in revision 3 (correction A).** Revision 2 called `1/(n+1)` an
information-theoretic resolution limit. That was imprecise. `1/(n+1)` is a **marginal
predictive probability**, correct under exchangeability and continuous observations, and
it is not a guaranteed conditional exceedance probability for any particular observed
sample. Three distinct quantities, kept separate:

| Quantity | Value | What it is |
|---|---|---|
| **ECDF granularity** | `1/n` | the step size of the empirical distribution function. A statement about the estimator's resolution. |
| **Marginal predictive exceedance** | `1/(n+1)` | `P(X_new > sample maximum)` for *n* iid continuous observations, averaged over samples. Uses `n+1` observations, hence the different denominator. **Not** conditional on the sample you actually hold. |
| **Distribution-free tolerance** | `P(F(X₍ₙ₎) ≥ 0.99) = 1 − 0.99ⁿ` | the confidence that the sample maximum covers at least 99% of the population. Follows from `F(X₍ₙ₎) ~ Beta(n, 1)`. |

The tolerance result is the one that bears on arming a safety pathway, and it is far more
demanding than revision 2 implied:

| n (weeks) | ECDF `1/n` | predictive `1/(n+1)` | `P(F(max) ≥ 0.99)` |
|---:|---:|---:|---:|
| 13 | 0.0769 | 0.0714 | **0.1225** |
| 26 | 0.0385 | 0.0370 | 0.2300 |
| 52 | 0.0192 | 0.0189 | 0.4070 |
| 100 | 0.0100 | 0.0099 | 0.6340 |
| **299** | 0.0033 | 0.0033 | **0.9505** |

`1 − 0.99ⁿ ≥ 0.95` requires `n ≥ ln(0.05)/ln(0.99) = 298.07`, so **299 independent
observations** are needed for the sample maximum to cover at least 99% of the population
with at least 95% confidence. **At n = 13 that confidence is only 12.25%.**

What this does and does not license saying:

- It **does** say that a 99th-percentile claim from a quarter's data is unsupported
  distribution-free, and that closing that gap by observation alone would take years at
  one observation per bin per week.
- It **does not** say that 1% is unreachable in principle. A parametric extrapolation
  reaches it, which is exactly what the robust estimator does — and §6.4's companion
  table below shows what that costs when the shape assumption is wrong.
- It **is not** an information-theoretic bound and must not be described as one.

Tail misspecification makes the cost concrete.
`eval/m5/tail_misspecification_check.py` keeps the estimator assuming lognormal while the
data come from other laws:

| n | data law | `empirical` × tgt | `robust_pooled_sigma` × tgt |
|---:|---|---:|---:|
| 13 | normal (correct) | 5.79 | **1.48** |
| 13 | Student-t df 3 | 5.63 | 4.17 |
| 13 | Laplace | 5.65 | 4.75 |
| 13 | uniform (light) | 6.02 | **0.00** |
| 26 | Student-t df 3 | 3.04 | **4.06** |
| 26 | Laplace | 3.13 | **4.75** |

The misspecification error **does not shrink with data** — 4.17× at 13 weeks, 4.06× at
26. It is model bias, not sampling noise.

**Mechanism, identified in revision 3.** The heavy-tailed and bimodal failures are not
generic "misspecification": they have one cause, which is that **a MAD-based scale
estimator measures the core and not the tail**. For standardised unit-variance laws the
MAD-implied sigma is 0.999 for normal but **0.654** for Student-t(3), **0.725** for
Laplace and **0.648** for the bimodal mixture, while for the bounded uniform it is
**1.285**. The estimator therefore sets the threshold too low for heavy-tailed laws and
too high for light ones, by construction. That is a property of choosing a robust scale,
accepted deliberately for its variance behaviour (§6.2), and it is the reason §7 forbids
attaching a probability to the result.

Tail misspecification makes it concrete. `eval/m5/tail_misspecification_check.py` keeps
the estimator assuming lognormal while the data come from other laws:

| n | data law | `empirical` × tgt | `robust_pooled_sigma` × tgt |
|---:|---|---:|---:|
| 13 | normal (correct) | 5.79 | **1.48** |
| 13 | Student-t df 3 | 5.63 | 4.17 |
| 13 | Laplace | 5.65 | 4.75 |
| 13 | uniform (light) | 6.02 | **0.00** |
| 26 | Student-t df 3 | 3.04 | **4.06** |
| 26 | Laplace | 3.13 | **4.75** |

The misspecification error **does not shrink with data** — 4.17× at 13 weeks, 4.06× at
26. It is model bias, not sampling noise.

### 6.5 The cap — revision 1 overclaimed, and the measurement says so

**Review item 6 asked for both consequences to be measured rather than assumed. They
were, and the result contradicts revision 1.**

`eval/m5/threshold_cap_tradeoff.py`, 6000 replications, cap 480 min, six families
including bimodal and drifting behaviour. Capped and uncapped were **identical on every
metric in every family**, because the cap binds only **0.2% to 5.6%** of the time:

| family | drift | exc × tgt | delay median (min) | delay p90 (min) | cap binds | burden/wk if all 168 armed |
|---|---|---:|---:|---:|---:|---:|
| normal | no | 1.68 | 123.3 | 287.0 | 2.5% | 2.82 |
| normal | yes | 2.55 | 108.2 | 271.4 | 2.7% | 4.28 |
| t3 | no | 4.56 | 73.0 | 140.2 | 0.2% | 7.66 |
| laplace | no | 5.32 | 82.1 | 184.3 | 0.8% | 8.93 |
| uniform | no | 0.00 | 174.5 | 398.1 | 5.6% | 0.00 |
| bimodal | no | 11.12 | 76.5 | 164.2 | 1.1% | 18.68 |

**Revision 3: the "identical on every metric" claim was wrong, and the corrected
conclusion favours the cap.** If the cap binds in 0.2–5.6% of replications then the
capped and uncapped thresholds *differ* in at least those cases, and unchanged aggregate
medians establish nothing. `eval/m5/cap_paired_verification.py` inspects the unrounded
paired differences, after first confirming with a forced-binding control that the two
calculation paths — `max(raw, FLOOR)` and `min(max(raw, FLOOR), CAP)` — are genuinely
separate expressions:

| family | drift | thresholds changed | median ΔT (min) | max ΔT (min) | mean Δexceedance | max Δexceedance |
|---|---|---:|---:|---:|---:|---:|
| normal | no | 152 (2.5%) | 113.9 | **2780.9** | 1.83e−05 | 3.00e−05 |
| normal | yes | 163 (2.7%) | 140.0 | 1813.6 | 1.99e−05 | 3.00e−05 |
| t3 | no | 13 (0.2%) | 113.8 | 472.4 | 5.97e−04 | 1.48e−03 |
| t3 | yes | 17 (0.3%) | 115.8 | 614.8 | 7.76e−04 | 1.67e−03 |
| laplace | no | 49 (0.8%) | 131.5 | 1286.3 | 6.76e−04 | 1.70e−03 |
| laplace | yes | 44 (0.7%) | 116.1 | 1271.6 | 6.21e−04 | 1.70e−03 |
| uniform | no | 337 (5.6%) | 93.2 | 788.3 | **0.00** | **0.00** |
| uniform | yes | 218 (3.6%) | 104.7 | 1182.6 | 0.00 | 0.00 |
| bimodal | no | 69 (1.1%) | 184.4 | 1359.9 | 6.06e−05 | 7.50e−05 |
| bimodal | yes | 77 (1.3%) | 193.4 | **3491.6** | 5.82e−05 | 7.50e−05 |

ΔT is uncapped minus capped, so it is the delay the cap removes. Δexceedance is capped
minus uncapped, so it is the burden the cap adds.

**Corrected conclusion: the cap is rarely active and highly consequential when active.**
Where it binds it removes a **median 93–193 minutes** of detection delay, and in the worst
observed case **2781 minutes — over 46 hours** — for an added exceedance of at most
**0.0017**, and exactly **zero** under the bounded family. That is a strongly favourable
trade in precisely the cases it applies to: an uncapped threshold of 2840 minutes means
the inactivity pathway would wait nearly two days, which is not a safety net.

Revision 2 called the cap "nearly inert" and said it "improves nothing". **That was wrong
in both directions**: wrong to say the outputs were identical, and wrong about the value.
The aggregate medians were unchanged because the cap only ever lowers thresholds that
were already far out in the upper tail of the *estimate*, where realised exceedance is
near zero either way — so the median and p90 of exceedance cannot move. The aggregate
statistics were hiding the effect, not measuring it. **Keep the cap**, as a guard against
pathological estimates, and describe it by its conditional effect rather than by its
average effect.

**Revision 1's separate claim that the cap rescues the light-tail failure remains
wrong, and that retraction stands.** Under the bounded `uniform` law the true support
maximum is about 92 min, while the median threshold is 174 min and the p90 is 398 min.
The cap does bind in 5.6% of those replications — more often than in any other
family — but the paired table shows Δexceedance of exactly **zero**, because lowering a
threshold from, say, 900 min to 480 min is still far above the 92-minute support maximum.
The pathway never fires either way. To bite, a cap would have to sit near 92 min, which is
unknowable in advance and would wreck the night bins. This is the one failure the cap
genuinely cannot address.

**The correct mitigation for that failure is shadow mode** (§5.2), where a pathway that
would never have fired shows up as zero would-be check-ins before any user is affected.
Not a cap.

Also visible: `bimodal` is the worst family at **11.1× target**, and occasional long
lie-ins are a thoroughly realistic feature of an older person's week. Behaviour `drift`
roughly doubles the normal-family error, from 1.68× to 2.55×, which is the argument for
bounded retention (§8) so the baseline tracks change.

### 6.6 When the floor binds — revision 2's claim was wrong

**Corrected in revision 3 (correction C).** Revision 2 claimed the 60-minute floor
dominates ordinary daytime personalisation. **It does not**, and the arithmetic settles
it. At the nominal configuration — median gap 25 min, σ_log = 0.75, z = 2.3263:

```
25 × exp(2.3263 × 0.75) = 25 × 5.7244 = 143.11 minutes
```

**143.11 min is well above the 60-minute floor, so the floor does not bind.** Nor does it
bind at lower targets under a correctly specified law: p = 0.95 gives 85.84 min and
p = 0.90 gives 65.37 min, both still above 60.

**What part D actually showed.** The median threshold of exactly 60.0 min appeared only
for the **heavy-tailed and bimodal** families at p = 0.90 and 0.95. The cause is the
mechanism identified in §6.4: a MAD-based scale estimator measures the core, not the
tail, so for those laws σ̂ is substantially below the true spread —

| family | MAD-implied σ̂ at unit variance | T at p = 0.99 | T at p = 0.90 | floor binds at p = 0.90? |
|---|---:|---:|---:|---|
| normal | 0.999 | 142.8 | 65.3 | no |
| uniform | 1.285 | 235.5 | 86.0 | no |
| Laplace | 0.725 | 88.6 | 50.2 | **yes** |
| Student-t(3) | 0.654 | 78.3 | 46.9 | **yes** |
| bimodal | 0.648 | 77.4 | 46.6 | **yes** |

So the floor binds in a **narrow and identifiable combination**: a sub-nominal target
*and* a distribution whose robust scale understates its spread. It does not bind at the
nominal 99th-percentile configuration, and the claim must not be generalised there
without evidence.

**What survives the correction.** The floor is still a first-class engineering and
user-research parameter (§11 decision 2), for two reasons that do not depend on the
retracted claim. It is the operative threshold for any bin whose typical gaps are short,
where `median × exp(z σ)` can fall below it legitimately. And it is the guard against a
contaminated or degenerate scale estimate producing an absurdly short threshold — the
lower-bound counterpart to the cap's upper bound, and the §6.3 zero-MAD case shows it is
reached in practice. Its value should come from user research on burden, not from these
simulations.

### 6.7 Sample requirements

Stated in **distinct observation days**, with §2.4's discount applied where it bites.

| Quantity | Provisional requirement | Note |
|---|---:|---|
| per-bin observation days (`centre`) | 13 | one per week; 13 ≈ one quarter |
| per-category observation days (`sigmaPooled`) | 90 | C2 gives 7 bins × 13 weeks = 91 nominal, drawn from **separate** episodes, so no discount |
| discount if a category pools hours within one episode | **not hard-coded** | §2.4; the measured 5× is specific to that process and estimator. It is the reason C4/C5 are not proposed, not a divisor in code |

**These are provisional engineering choices, every one of them** (§11 decision 4, and the
engineering corrections). 13 and 90 are not derived from the tolerance result in §6.4,
which would demand 299. They are the point at which the estimator's *variance* becomes
tolerable in simulation, which is a weaker and different justification, and they are
stated as such. Nothing here licenses arming.

---

## 7. Five quantities that must never be conflated

**Review item 7, and the reviewer's arithmetic is correct and now recorded here.**

| # | Quantity | What it is |
|---|---|---|
| 1 | **Hourly exceedance probability** | P(one hourly observation exceeds its threshold). What `z` nominally targets, and what every table above reports. |
| 2 | **Probability of initiating a check-in** | What the person actually experiences. Lower than 1 aggregated naively, because of eligibility, episode deduplication and re-arming. |
| 3 | **Check-ins per person per week** | The burden figure that matters to a user, and the one Part XIV.1 asks for. |
| 4 | **False external contact alerts** | What reaches the family. Governed by the verification gate, **not** by any threshold. Part XIV asks for these per 30 days. |
| 5 | **Detection sensitivity** | Share of genuine events detected. Nothing in this document measures it. |

**A 1% hourly exceedance probability is not a 1% weekly false-alarm probability.** If all
168 hourly categories were evaluated and each had a 1% exceedance probability, the
**expected number of exceeding categories would be 1.68 per week**. Expectation is linear,
so this holds **whatever the dependence** between hours — a point worth stating, because
§2.4 shows the dependence is severe.

That 1.68 is still not 1.68 check-ins per week. It is reduced by: bins not yet armed
(§5.2); episode deduplication, since a run of consecutive exceeding hours inside one
inactivity episode must produce at most one check-in (§9); re-arming rules; and the
home-context and coverage conditions. Each reduction must be specified and measured, not
assumed.

**Never claimed**, in the pitch, the submission, the UI or a commit message: that the
threshold gives a 1% false-alarm probability or any probability; that it is a "99th
percentile" in any calibrated sense; or any sensitivity or false-alarm figure for this
pathway that was not measured in trials.

**May be claimed:** "longer than this person's usual range for this time of week"; and
the measured check-in rate from household trials with its Wilson interval (Part XIV.4).

**The threshold is NOT an unconditional detection-delay guarantee** (revision 3,
engineering correction). Revision 2 listed "the detection-delay bound the configuration
implies" as claimable. It is not, because the threshold bounds the delay only when
everything else holds: the service is running, both anchors are present, coverage is
adequate, home context is known true, the bin is armed, and no exclusion applies. Fail any
of those and the pathway returns an unavailable status and the delay is **unbounded**.
Part II's observability limits apply with full force here. The honest form is conditional:
"when the routine pathway is available and armed for that hour, it requests a check-in
once the gap exceeds the threshold" — which also makes clear why coverage reporting under
F7 is not an optional extra but the thing that makes the statement meaningful.

UI copy follows DESIGN.md §3.6 and stays plain and warm — "Your phone hasn't moved for a
while. Are you OK?" — never a statistic. DESIGN.md's ban list forbids engineering
readouts on user screens in any case.

---

## 8. Proposed data contract

**Presented for approval, not implemented.** Types only.

```kotlin
/** One accepted (bin, local date) occupancy maximum. Spec 2.2. */
data class RoutineObservation(
    val hourOfWeek: Int,              // 0..167, Monday 00:00 = 0, home zone
    val localDate: LocalDate,         // the day identity v1 lacked
    // Spec 3, revised. A UTC OFFSET IS NOT ENOUGH: +04:00 is shared by several zones, and
    // an offset cannot distinguish a zone change from an ordinary DST transition within
    // one zone. Store the IANA zone id, plus a version that increments whenever the
    // configured home zone changes, so observations are grouped by configuration epoch
    // and never silently re-indexed.
    val homeZoneId: String,           // e.g. "Asia/Dubai"
    val homeZoneConfigVersion: Int,
    val maxGapMinutes: Double,        // y(d, h); stored unmodified, zero included (spec 4.1)
    val coverageFraction: Double,     // 0.0..1.0; spec 2.3. Does NOT bound the error
    val episodeId: Long?              // which inactivity episode produced it; spec 2.4
)

/** Why an occupancy was not accepted. Spec 2.3, 3. */
enum class ExclusionReason {
    INSUFFICIENT_COVERAGE, ANCHOR_UNDEFINED, INCIDENT_WINDOW, USER_PAUSED,
    DEGRADED, EXCEEDS_SANITY_BOUND, CLOCK_JUMP, ZONE_OFFSET_CHANGED,
    DST_TRANSITION, USER_FLAGGED_UNREPRESENTATIVE
}

/** "Unknown" is representable. Spec 4. */
data class ActivityAnchors(
    val minutesSinceMotion: Double?,
    val minutesSincePhoneUse: Double?
)

enum class RoutineStage { INSUFFICIENT_HISTORY, SHADOW, ARMED }   // spec 5.2

enum class RoutineStatus {
    UNUSUAL_INACTIVITY, WITHIN_ROUTINE,
    AWAY_FROM_HOME, HOME_CONTEXT_UNKNOWN,
    COVERAGE_UNAVAILABLE, INSUFFICIENT_HISTORY
}

data class RoutineResult(
    val hourOfWeek: Int,
    // Spec 5.1: four INDEPENDENT fields, so simultaneous conditions cannot mask a
    // physical coverage fault behind a statistical one. `status` is derived for display.
    val stage: RoutineStage,
    val homeContext: Boolean?,                 // true / false / unknown
    val anchorsAvailable: Boolean,             // both present? spec 4
    val coverageAdequate: Boolean,             // physical monitoring; read by the watchdog
    val status: RoutineStatus,                 // derived summary, display only
    val currentGapMinutes: Double?,            // null when an anchor is missing
    val distinctObservationDays: Int,          // NOT a count of readings
    val categoryObservationDays: Int,
    val centreMinutes: Double?,                // developer screen only
    val pooledSigmaLog: Double?,
    val binsInPooledScale: Int,                // spec 6.3 degenerate cases: is it thin?
    val effectiveThresholdMinutes: Double?,    // null unless a threshold exists
    val thresholdClamp: ClampReason?,          // FLOOR, CAP or null
    val meanCoverageFraction: Double?,         // spec 2.3
    val excludedOccupancyRate: Double?         // spec 2.3
) {
    /** True only in ARMED. In SHADOW a would-be check-in is logged, never raised. */
    val mayRequestCheckIn: Boolean
        get() = stage == RoutineStage.ARMED && status == RoutineStatus.UNUSUAL_INACTIVITY
    /** Nothing may read an unavailable result as reassurance. Spec 0 rule 1. */
    val impliesSafety: Boolean get() = false
}
```

**Storage**, per decision 0005: **on-device only**, in the `:data` module's Room
database. Bounded by construction, one row per (bin, date), and additionally by a
provisional retention of the most recent **26** observations per bin, so history stays
bounded and tracks behavioural change (§6.5 shows drift roughly doubles the error).

**Excluded from cloud backup and device transfer — implemented in revision 3.** On-device
storage is not on-device if Android's Auto Backup copies it to Google Drive. The
application had `allowBackup="true"` with both rules files still at Android Studio's
commented-out template defaults, so a future routine database would have been backed up by
default. `app/src/main/res/xml/backup_rules.xml` and
`app/src/main/res/xml/data_extraction_rules.xml` now exclude the `database`, `file` and
`external` domains from **cloud backup and from device-to-device transfer**, and the
heartbeat CSVs were already safe in `noBackupFilesDir`. The exclusions are deliberately in
place **before** any routine storage exists, so the default cannot leak it later.

**Diagnostic exports are covered by the same rule.** Any developer-screen export, bug
report attachment or support bundle must exclude routine observations and every derived
distribution. An incident summary may state the *reason* for a check-in in words; it may
never carry the histogram, the distribution or the threshold.

---

## 9. Integration

**Approved, review item 2.** M5 is an **independent check-in override**. It does **not**
contribute a log-likelihood ratio to the fusion engine.

- **M5 never bypasses the verification gate and never notifies contacts.** It requests a
  check-in through `VerificationGate`, exactly as the alarm pathway does. Part VI.3's
  invariant stands: nothing reaches the circle without a check-in or a cancel window.
- **The same lack of activity must not be counted twice.** Routine inactivity and
  post-impact immobility both measure "not moving". With M5 as an override and no
  `ROUTINE` evidence, the double count is structurally impossible rather than merely
  avoided by tuning.
- **One continuous inactivity episode produces at most one check-in.** A run of
  consecutive exceeding hours inside one episode is one event. Re-arming requires an
  intervening activity anchor, and an existing deadline is never extended — the same
  hazard already handled for repeated check-in requests and repeated explicit help.
- `COVERAGE_UNAVAILABLE` routes to the **watchdog**, not the incident path.

### 9.1 Removing `EvidenceGroup.ROUTINE` — impact audited

**Asked for in review item 2: check all references, tests and persistence before
removing.** Done. Current references:

| Site | What it is | On removal |
|---|---|---|
| `Evidence.kt:9` | the enum constant | delete |
| `FusionConfig.kt:31` | map entry, τ = 300 s, κ = 0.30, both invented, neither in the PDF's five groups | delete |
| `FusionConfig.forGroup` | `groups.getValue(group)`, throws on a missing key | consistent: removing from both enum and map leaves no gap. **Corrected in revision 3:** the two partial removals are *not* equivalent. Deleting the enum constant while a reference to it remains is a **compile error**, caught immediately. Deleting only the `FusionConfig` map entry **compiles cleanly and throws `NoSuchElementException` at runtime**, inside the detection core, on the first evidence of that group. Only the first failure mode is safe; the second is exactly the kind of latent fault this project cannot afford. **Remove the map entry and the enum constant in the same commit**, and let the compiler prove the references are gone |
| **`FusionEquivalenceTest.kt:75`** | **`EvidenceGroup.values()`**, then `groups[random.nextInt(groups.size)]` | **`groups.size` changes 6 → 5, which shifts every subsequent draw from the seeded stream.** The 10,000 cases become 10,000 *different* valid cases. The test still passes, because it compares against an independent reference implementation, but the recorded maximum error `1.4210854715202004E-14` will change and the archived evidence for that figure becomes stale |
| persistence | **none exists**; no Room, no `@Entity`, no serialisation, no reliance on `ordinal` | nothing to migrate. The v2 store holds observations, not evidence groups, so none arises later either |

**Recommendation:** remove `ROUTINE` as part of implementing v2, not before — v1 and its
characterisation tests are still the live code. Leaving the group in place would keep two
invented parameters looking authoritative.

**Preserve the equivalence experiment, do not replace its results (revision 3).** The
numerical-equivalence suite itself is **kept unchanged** — it tests the fusion
accumulator, which this removal does not touch. What changes is the input stream it
happens to generate. Therefore:

- the archived evidence for `1.4210854715202004E-14` under the **six-group**
  configuration stays where it is, and is **not** overwritten;
- the post-removal run is archived **alongside** it, under a **five-group** label, with a
  `PROVENANCE.txt` recording the commit, the group count and the reason the stream moved;
- both figures are reported together, so the record shows a configuration change rather
  than a silently different number.

Replacing the historical measurement would destroy the only evidence that the accumulator
was verified under the configuration that was actually shipped at the time.

---

## 10. Provisional parameters

Every one is a development value. **None is measured.**

| Parameter | Provisional | Fixed by |
|---|---:|---|
| `c_min` coverage fraction | 0.90 | E1 coverage data |
| sanity bound on `y` | 18 h | real routine data |
| post-incident exclusion | 24 h | user research |
| clock-jump exclusion | 60 s | E1 |
| `z` | 2.3263 | Part VI.6 step 3; and see §6.4 on what it cannot mean |
| `absoluteFloorMinutes` | 60 | user research on burden. **§6.6: more influential than expected** |
| `sanityCapMinutes` | 480 | **§6.5: nearly inert. A guard, not a lever** |
| category structure | **C2 hour-of-day** | §6.3, on evidence; revisit on real data |
| per-bin observation days | 13 | §6.7 |
| per-category observation days | 90 | §6.7 |
| retention per bin | 26 observations | trials; §6.5 drift |
| MAD small-sample correction | not yet applied | §6.3, choose for final n |
| stage 2 → 3 eligibility | **unset, and automatic arming disabled** | **trial data only**; §5.2, §11 decision 4 |
| `epsilonMinutes` log guard | 0.5 | §4.1; numerical, not a modelling claim |
| floor-dominated bin exclusion | > 20% at the floor | §4.1 |
| minimum bins for a pooled scale | half the category | §6.3 degenerate cases |
| episode-dependence discount | **not hard-coded** | §2.4, §6.7 |

**Every value in this table is provisional**, including the 60-minute floor, the
480-minute cap, the 18-hour exclusion bound, the 13 observation-day and 90 category-day
requirements, and the 26-observation retention window. None is measured. None is derived
from the §6.4 tolerance result, which would demand 299 observations. They are development
values chosen so the estimator's variance is tolerable in simulation, and they are to be
revisited against real phone activity data.

---

## 11. Decisions — recorded, with what remains open

**Aanya's independent review of revision 2 settled all six questions. The direction is
approved for future shadow-mode implementation. AUTOMATIC ARMING IS NOT APPROVED.**
Recorded in `docs/decisions/0010-m5-v2-review-decisions.md`.

| # | Question from revision 2 | Decision |
|---|---|---|
| 1 | Category structure | **C2 hour-of-day, accepted provisionally.** 168 hour-of-week *location* estimates; 24 hour-of-day pooled *scale* categories |
| 2 | Status of the floor | **First-class engineering and user-research parameter.** But revision 2's dominance claim is **qualified and corrected** — see §6.6 |
| 3 | What `z` encodes | **Retain z = 2.3263 as a configurable experimental tuning constant.** Never to be read as a calibrated 99th percentile or a 1% false-alarm probability |
| 4 | Shadow duration and eligibility | **Invent nothing before trial data. Automatic arming stays disabled.** Explicitly labelled synthetic demonstrations are permitted independently of deployment eligibility |
| 5 | Time-zone change behaviour | **Preserve history without silent re-indexing.** Store a zone **identifier and configuration version**; an offset alone is insufficient |
| 6 | Multimodality | **No automatic detection yet.** With 13 observations a modality classifier would itself be unreliable. Investigate through chronological replay, shadow-mode results and user feedback |

### What remains genuinely open

These are not decisions deferred for convenience; each needs data that does not exist.

1. **Every eligibility threshold** for arming (§5.2). Named, not valued, by decision.
2. **The floor's value** (§6.6), from user research on burden.
3. **Whether C2 survives real data** (§6.3). Accepted *provisionally*, on simulation
   evidence from an assumed episode process.
4. **Whether bimodal behaviour is common** (§6.5 worst family, 11.1× target). To be
   investigated by replay and user feedback, not by an automatic classifier.
5. **The MAD small-sample correction factor** (§6.3), to be chosen for the final *n*.

### Superseded open questions from revision 2

1. **Is C2, hour-of-day, accepted** as the category structure, given that it is best or
   tied-best in all three scenarios and needs no weekend assumption? C3 is its equal when
   the weekend is guessed right, and worse when it is not.
2. **The floor finding (§6.6) scopes the product claim.** For ordinary daytime hours the
   60-minute floor, not the personal statistics, sets the threshold. Should M5 be
   described as personalising mainly the *long-gap* hours, and should the floor be
   treated as a first-class parameter for user research rather than a backstop?
3. **What target should `z` encode at all**, given §6.4 shows 1% is unresolvable from a
   quarter's data? Options: keep 2.3263 and describe it only as a tuning constant;
   target a resolvable quantile and accept the burden; or set it from shadow-mode
   would-be rates per person, which is adaptive and needs care.
4. **Shadow-mode duration and eligibility thresholds** (§5.2) — these must come from
   trial data, so the question is what minimum we are willing to arm on.
5. **Time-zone change (§3):** confirm that excluding observations recorded under a
   different home-zone offset, rather than re-indexing them, is the behaviour you want.
   It is the safe choice and it discards data after a move.
6. **`bimodal` is the worst family at 11.1× target** (§6.5), and occasional long lie-ins
   are realistic. Should the model detect multimodality and refuse to arm a bin whose
   history looks bimodal, rather than fitting a single centre and scale through it?

---

## 12. Characterisation-test lifecycle

**Approved, review item 8.** When v2 is implemented:

- The v1 characterisation tests and their results **stay in Git history**. Commit
  `2e47fa3` is the record of v1's measured behaviour and is never rewritten.
- Part A tests, which pin arithmetic meant to survive, are **carried over** and must keep
  passing.
- Part B tests, which document v1 defects, are **replaced by v2 regression tests**
  asserting the corrected behaviour — one new test per defect, so the correction is
  pinned as positively as the defect was. The commit message and a decision record state
  which Part B test each new test replaces, and why.
- **No intentionally failing test is left in the active suite.** Part B's "expected to
  fail" status is a transitional contract that ends when v2 lands, in the same commit.
- **No test is silently disabled, no assertion is weakened to obtain a green build, and
  `@Ignore` is not used** to park a failure. A failing build is a finding.
- **Historical results are archived, never replaced** (revision 3). The evidence under
  `~/Desktop/SOSwitch-Evidence/` for each milestone stays as recorded. A run under a
  changed configuration — notably the five-group equivalence run of §9.1 — is archived
  **alongside** the six-group run with its own `PROVENANCE.txt`, not written over it.
