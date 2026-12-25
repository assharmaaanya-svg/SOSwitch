# IMU impact features, version 1

Written on 25 December 2026 for the IMU milestone (`docs/plans/next-milestone-2027-01.md`,
approved the same day). It implements Part IV.1 of the architecture (pp. 10 and 11) as
pure Kotlin in `com.soswitch.app.sensing.imu`. Where the architecture leaves a choice open,
the choice is stated here as an interpretation, with the reason, so that it can be changed
deliberately rather than discovered later.

Nothing in this document is evidence of fall detection accuracy. The features describe the
shape of an acceleration signal. Whether they separate falls from ordinary handling is what
M1 and E7 must establish on real data.

## 1. Units and conventions

| Quantity | Unit inside the code | Unit in features and records |
|---|---|---|
| Acceleration from Android | m/s², the `TYPE_ACCELEROMETER` convention, gravity included | g, dividing by g0 |
| Standard gravity g0 | 9.80665 m/s², the defined value | |
| Time | nanoseconds from `SensorEvent.timestamp` (monotonic since boot) | seconds or milliseconds |
| Jerk | g per second | g/s |
| Angle | degrees | degrees |

Durations always come from the sensor timestamps, never from an assumed 50 Hz. Experiments
006 to 012 delivered anything from 50 to 100 callbacks per second, and the lock-off runs had
gaps of up to 42 s, so a fixed sample interval would be wrong in both directions.

## 2. Signal vector magnitude

For a sample a = (ax, ay, az) in m/s²:

    SVM = sqrt(ax² + ay² + az²)

It does not depend on how the phone is turned, because rotating a vector does not change its
length. A phone lying still reads about 1 g whatever its orientation; free fall reads near 0
because the sensor and the phone fall together; an impact reads well above 1 g.

Hand example: a = (3, 4, 12) m/s² gives sqrt(9 + 16 + 144) = sqrt(169) = 13 m/s², which is
13 / 9.80665 = 1.325631 g.

## 3. Gravity estimate

The architecture's first-order low-pass filter is

    g[n] = alpha · g[n−1] + (1 − alpha) · a[n],   alpha = tau / (tau + dt)

with tau = 1 s. Here dt is the **measured** interval between this sample and the previous
one, so alpha changes when the delivery rate changes.

Where alpha comes from: the filter is the discrete form of dg/dt = (a − g) / tau. Replacing
the derivative with a backward difference, (g[n] − g[n−1]) / dt = (a[n] − g[n]) / tau, and
solving for g[n] gives exactly the formula above. At dt = 0.02 s, alpha = 1 / 1.02 =
0.980392, the architecture's "about 0.98".

Boundary behaviour, all tested:

| Case | Behaviour | Why |
|---|---|---|
| First sample | g = a | there is no history, and any other start would be invented |
| dt ≤ 0 (repeated or out-of-order timestamp) | sample ignored, counted | the formula needs a positive interval, and Experiment logs have recorded out-of-order timestamps |
| Very long dt, such as after sleep | alpha tends to 0, so g resets towards a | correct: an estimate that old carries no information |
| tau ≤ 0 or not finite | rejected at construction | the formula is undefined |

## 4. The candidate gate and the impact peak

The full features are computed only when SVM exceeds a candidate threshold, 2.5 g in the
architecture, marked illustrative. The comparison is strict (SVM > 2.5 g), because the text
says "exceeds".

**Interpretation 1, the peak.** The architecture does not say which sample is the impact
when several exceed the gate. Here the first crossing opens a 0.5 s search, and the impact
time tp is the sample with the largest SVM within it, the earliest one if two are equal.
Half a second covers the spike of one impact without merging two separate events.

After a candidate, no new candidate opens until the features for the current one have been
computed, so one impact gives one feature vector.

## 5. The four multiphase features

All windows are measured from tp on the sensor clock.

**Pre-impact minimum.** The smallest SVM in [tp − 1 s, tp). Values well below 1 g suggest
free fall before the impact. If the window has no samples the feature is missing, not 1 g.

**Peak and jerk.** Peak = SVM at tp. Jerk = the largest |SVM[n] − SVM[n−1]| / dt over pairs
of consecutive samples in [tp − 1 s, tp + 0.5 s], with dt measured.

**Interpretation 2, the jerk window.** The architecture gives the formula but not the range.
This range covers the fall and the impact spike, and excludes the later stillness, where
small differences divided by small intervals would only add noise.

**Orientation change.** theta = arccos( (gpre · gpost) / (|gpre| |gpost|) ), in degrees.

**Interpretation 3, the gravity windows.** The architecture says gravity is "averaged over
1 s windows 2 s before and 2 s after the impact". Here that means gpre is the mean
acceleration vector over [tp − 3 s, tp − 2 s) and gpost the mean over (tp + 2 s, tp + 3 s].
Each window starts 2 s from the impact, so neither contains the impact itself. The mean of
raw acceleration over a second in which the phone is roughly still is its gravity vector;
the low-pass filter of section 3 is not used here because, with tau = 1 s, its output 2 s
after an impact still carries part of the impact.

Two guards keep arccos defined. The cosine is clamped to [−1, 1], because rounding can
produce 1.0000000000000002 for parallel vectors and arccos of that is NaN. And if either
mean vector has a length below 1e−9 m/s², the angle is missing rather than computed, because
the direction of a zero vector does not exist.

Hand example: gpre = (0, 0, 9.81) and gpost = (9.81, 0, 0) have a dot product of 0, so
theta = arccos(0) = 90°, a phone that went from flat to on its edge. Identical vectors give
0°. Opposite vectors give 180°.

**Post-impact stillness.** The population standard deviation of SVM, in g.

**Interpretation 4, the stillness window.** The architecture describes sliding 2 s windows
for T seconds after the impact. With T = 3 s, so that the whole feature vector fits the
6 s window M1 expects (Part V), this version uses the last such window, (tp + 1 s, tp + 3 s],
which starts after the impact has rung down. The population form, dividing by N, is used
because the window is the whole of what is being described, not a sample from something
larger.

Hand example: SVM values 1, 2, 3, 4 g have mean 2.5 and squared deviations 2.25, 0.25,
0.25, 2.25, summing to 5; divided by 4 that is 1.25, and the square root is 1.118034 g.

## 6. Validity

A feature vector is marked **invalid**, with its reason, if any gap between consecutive
samples inside [tp − 3 s, tp + 3 s] exceeds 100 ms, five times the nominal 20 ms interval.
The vector is still recorded, so the number of invalid candidates can be counted, but it
produces no evidence. A missed stretch of signal inside the window would make every
feature unreliable, and the lock-off experiments show that such gaps happen.

## 7. Hand-calculated impact

A phone lies flat (a = (0, 0, g0)) and is sampled every 20 ms. At t = 3.00 s one sample reads
(0, 0, 3 g0). From the next sample on, the phone lies on its edge (a = (g0, 0, 0)).

| Feature | Value | Working |
|---|---|---|
| Peak | 3.0 g | the only sample above 2.5 g |
| Pre-impact minimum | 1.0 g | every sample in the second before reads 1 g |
| Jerk | 100 g/s | SVM rises from 1 g to 3 g in 0.02 s, 2 / 0.02; the fall back is the same size |
| Orientation change | 90° | (0, 0, g0) against (g0, 0, 0) |
| Stillness | 0 g | SVM is exactly 1 g throughout (tp + 1 s, tp + 3 s] |

This example is in `ImpactFeaturesTest`. A second, noisier signal is computed independently
by `eval/imu/reference_features.py` and compared to the Kotlin output to 1e−9.

## 8. The placeholder score

Until M1 exists there is no model and no calibrated probability, so there can be no true
log-likelihood ratio. The milestone still needs evidence to reach the fusion engine, so a
placeholder rule produces it, named and labelled as unvalidated everywhere it appears:

| Condition | Placeholder value | Group |
|---|---|---|
| valid features and peak above the gate | 2.0 | IMPACT |
| also stillness below 0.05 g | 1.2 | IMMOBILITY |
| invalid features | nothing | |

The two numbers are copied from the architecture's illustrative worked example in Part VI
(impact 2.0, stillness 1.2) so that the fusion maths behaves as already documented. They
are not estimates of anything. The evidence source is `imu-placeholder-unvalidated`, so
every log and record carries the label. This rule is to be deleted, not tuned, when M1
lands.
