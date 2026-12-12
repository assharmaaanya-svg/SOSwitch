# M5 routine model — revised specification (v2, revision 2)

- **Date:** 12 December 2026
- **Status:** **PROPOSAL, PRESENTED FOR REVIEW. Not implemented.** `RoutineModel.kt` is
  untouched.
- **Revision 2** incorporates Aanya's review of revision 1. Items 1, 2 and 8 of that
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

For local date *d* and bin *h* whose day-of-week matches *d*, let *W(d, h)* be the clock
hour on *d* corresponding to *h*. Then

```
y(d, h) = max over t in W(d, h) of G(t)
```

and the observation is `(h, d, y(d, h))`.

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
- **Remaining: coverage-induced truncation.** If the service dies mid-hour, the observed
  maximum is the maximum over the *covered* part, which is a downward-biased estimate of
  the hour's true maximum. Requiring `c(d, h) ≥ c_min` bounds this bias but does not
  remove it: an accepted hour at exactly `c_min = 0.90` can still miss the largest 10% of
  its window, and the missed part is disproportionately the *end* of the hour, where `G`
  is largest.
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
episodes are separate, not across **adjacent hours**, where they are shared. Any
sample-size requirement stated in bin-observations must be divided by about 5 for
categories that pool hours within one episode.

---

## 3. Time, time zones and contamination

**Approved, review item 1.**

- **A configured home time zone**, set at onboarding, assigns observations to local
  dates and hour-of-week bins. The device's current zone is **not** used for indexing.
- **Monotonic time** (`SystemClock.elapsedRealtime`, per Part VI.7) measures every
  elapsed duration. Wall-clock time is used only for indexing.
- **Historical observations are never silently reinterpreted.** Each stores the home-zone
  offset that was in force when it was recorded. If the configured home zone changes,
  observations recorded under the old offset are **marked** with it and excluded from
  categories computed under the new one, rather than re-indexed.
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

Taking the minimum of known anchors is retained from v1 and is right: it encodes the
conjunction "has not moved **and** has not been used" from Example 5, and is the
conservative direction.

A **missing** anchor must not be dropped from the minimum, because dropping it would make
the gap appear longer than it is known to be, which invents evidence. Nor may it be read
as 0. Both anchors are cheap and available whenever the service is healthy, so a missing
one indicates a coverage problem — the watchdog's business under F7, not the inactivity
rule's.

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

Provisional eligibility criteria for stage 2 → 3, **to be set from trial data, not from
these simulations**: a minimum shadow duration; a would-be check-in rate inside the
burden budget users set in interviews; a non-zero would-be rate, so a dead pathway is not
armed; and an exclusion rate below a bound, since §2.3's bias grows with it.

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

**Bias to fix.** Every fine structure shows a scale bias near −0.15. That is the
small-sample downward bias of MAD at n = 13, and it explains why the best median is 1.08×
rather than 1.00×. A finite-sample MAD correction is a cheap refinement and should be
applied; it is not in the proposed form yet because the correction factor should be
chosen for the final n, not for 13.

### 6.4 Tail resolution — the hard limit

**Review items 6 and 7.** `eval/m5/threshold_cap_tradeoff.py` part C.

Without a shape assumption, *n* observations resolve an exceedance probability no finer
than about `1/(n+1)`:

| n (weeks) | 1/(n+1) | vs a 1% target |
|---:|---:|---:|
| 13 | 0.0714 | 7.1× |
| 26 | 0.0370 | 3.7× |
| 52 | 0.0189 | 1.9× |
| 100 | 0.0099 | 1.0× |

At 13 weeks the finest resolvable rate is **7.1%**. Any 1% threshold built from 13
observations is therefore **extrapolation**, and the shape assumption it rests on cannot
be checked from 13 points. This is the deepest reason §7 forbids quoting a probability,
and it is independent of which estimator is used.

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

Two conclusions, one of them a retraction.

**The cap is nearly inert.** It is cheap insurance against a pathological estimate from
contamination or a coverage artefact, and it should be kept **as a safety guard, not as a
tuning parameter**. It must not be presented as improving performance, because measured
against these families it improves nothing.

**Revision 1's claim that the cap rescues the light-tail failure was wrong.** Under the
bounded `uniform` law the true support maximum is about 92 min, while the median
threshold is 174 min and the p90 is 398 min — both already **below** the 480 cap, yet
realised exceedance is exactly **zero**. The pathway never fires, and a cap at 480
changes nothing. To bite, a cap would have to sit near 92 min, which is unknowable in
advance and would wreck the night bins.

**The correct mitigation for that failure is shadow mode** (§5.2), where a pathway that
would never have fired shows up as zero would-be check-ins before any user is affected.
Not a cap.

Also visible: `bimodal` is the worst family at **11.1× target**, and occasional long
lie-ins are a thoroughly realistic feature of an older person's week. Behaviour `drift`
roughly doubles the normal-family error, from 1.68× to 2.55×, which is the argument for
bounded retention (§8) so the baseline tracks change.

### 6.6 The floor does more work than the statistics

Not asked for, but it fell out of the cap study and it matters.

With a 25-minute median daytime gap and log-scale σ = 0.75, the 60-minute absolute floor
already sits near the **88th percentile** of the distribution:
`25 · exp(1.2816 × 0.75) = 65 min` is the 90th, so 60 min is just below it. In part D of
the cap study, targeting p = 0.95 or 0.90 produced a median threshold of exactly 60.0
minutes in every heavy-tailed family: **the floor, not the personal statistics, was the
operative threshold.**

Consequence for the design: **for ordinary daytime hours M5's personalisation barely
bites.** It earns its place where typical gaps are genuinely long — night hours, and
people who are inactive for long stretches by habit. The product claim should be scoped
accordingly, and the floor should be understood as a parameter with real influence, to be
set from user research on burden, not as a formality.

### 6.7 Sample requirements

Stated in **distinct observation days**, with §2.4's discount applied where it bites.

| Quantity | Provisional requirement | Note |
|---|---:|---|
| per-bin observation days (`centre`) | 13 | one per week; 13 ≈ one quarter |
| per-category observation days (`sigmaPooled`) | 90 | C2 gives 7 bins × 13 weeks = 91 nominal, drawn from **separate** episodes, so no discount |
| discount if a category pools hours within one episode | ÷ 5 | §2.4; the reason C4/C5 are not proposed |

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

**May be claimed:** "longer than this person's usual range for this time of week"; the
measured check-in rate from household trials with its Wilson interval (Part XIV.4); and
the detection-delay bound the configuration implies, which is simply the threshold.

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
    val homeZoneOffsetSeconds: Int,   // spec 3; never reinterpreted
    val maxGapMinutes: Double,        // y(d, h)
    val coverageFraction: Double,     // 0.0..1.0; spec 2.3, so the bias is measurable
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
    val stage: RoutineStage,
    val status: RoutineStatus,
    val currentGapMinutes: Double?,            // null when an anchor is missing
    val distinctObservationDays: Int,          // NOT a count of readings
    val categoryObservationDays: Int,
    val centreMinutes: Double?,                // developer screen only
    val pooledSigmaLog: Double?,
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
| `FusionConfig.forGroup` | `groups.getValue(group)`, throws on a missing key | consistent: removing from both enum and map leaves no gap. A removal from only one would be a compile error, not a silent fault |
| **`FusionEquivalenceTest.kt:75`** | **`EvidenceGroup.values()`**, then `groups[random.nextInt(groups.size)]` | **`groups.size` changes 6 → 5, which shifts every subsequent draw from the seeded stream.** The 10,000 cases become 10,000 *different* valid cases. The test still passes, because it compares against an independent reference implementation, but the recorded maximum error `1.4210854715202004E-14` will change and the archived evidence for that figure becomes stale |
| persistence | **none exists**; no Room, no `@Entity`, no serialisation, no reliance on `ordinal` | nothing to migrate. The v2 store holds observations, not evidence groups, so none arises later either |

**Recommendation:** remove `ROUTINE` as part of implementing v2, not before — v1 and its
characterisation tests are still the live code. When it is removed, re-run the
equivalence suite and archive the new figure with a note that the seed stream changed and
why. Leaving the group in place would keep two invented parameters looking authoritative.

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
| stage 2 → 3 eligibility | unset | **trial data only**; §5.2 |

---

## 11. Open questions for Aanya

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
