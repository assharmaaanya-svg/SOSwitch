"""Derived results for IMU spec v2. Every number in the v2 text that is not a
literature value comes from this file. Synthetic examples only: no human data.

Run: python3 analysis_v2.py
"""
import math
import numpy as np
from scipy.stats import beta
from imu_reference import G0, NS, run as run_v1
from imu_reference_v2 import Sample, fixed_lag_jerk, clip_cumulative
import contextlib, io
with contextlib.redirect_stdout(io.StringIO()):
    import make_vectors as mv

out = {}

# ---------------------------------------------------------------- 1. sufficiency counterexample
# X in {a, b}, equal impact likelihood ratio (so the impact score s is identical),
# Z in {still, moving}. P(X|H) and P(Z=still|X,H):
pX = {1: {"a": 0.5, "b": 0.5}, 0: {"a": 0.5, "b": 0.5}}
pS = {1: {"a": 0.9, "b": 0.9}, 0: {"a": 0.9, "b": 0.1}}   # a = phone-drop-like, b = sit-down-like
true = {x: math.log(pX[1][x] / pX[0][x]) + math.log(pS[1][x] / pS[0][x]) for x in "ab"}
# a post model that only sees s cannot tell a from b: it learns the mixture within each class
mix = {h: sum(pX[h][x] * pS[h][x] for x in "ab") / sum(pX[h][x] for x in "ab") for h in (0, 1)}
approx = math.log(mix[1] / mix[0])
out["suff_true_a"] = true["a"]; out["suff_true_b"] = true["b"]; out["suff_approx"] = approx
print("1. sufficiency counterexample: true total LLR a=%.4f b=%.4f; score-only approx=%.4f for both"
      % (true["a"], true["b"], approx))

# ---------------------------------------------------------------- 2. nested posterior identity
pi = 0.2
for (pHX, pHXZ) in [(0.5, 0.9), (0.3, 0.1)]:
    lo = lambda p: math.log(p / (1 - p))
    lam_imp = lo(pHX) - lo(pi); lam_post = lo(pHXZ) - lo(pHX)
    assert abs(lam_imp + lam_post - (lo(pHXZ) - lo(pi))) < 1e-12
print("2. nested posterior: lambda_imp + lambda_post == logit P(H|X,Z) - logit pi (checked)")

# ---------------------------------------------------------------- 3. leakage simulation
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import GroupKFold
def simulate(rng, n_subj, per, n_noise):
    g = np.repeat(np.arange(n_subj), per)
    h = rng.integers(0, 2, g.size)
    subj = rng.normal(0, 0.7, n_subj)[g]          # person-level shift
    X = np.c_[rng.normal(h * 1.0 + subj, 1.0), rng.normal(0, 1.0, (g.size, n_noise))]
    Z = rng.normal(h * 1.0, 1.0)[:, None]          # Z independent of X given H: true coefficient 1.0
    return X, Z, h, g
def offset_fit(off, Zf, y):
    A = np.c_[Zf, np.ones(len(y))]; b = np.zeros(A.shape[1])
    for _ in range(100):
        eta = np.clip(off + A @ b, -30, 30); p = 1 / (1 + np.exp(-eta))
        W = p * (1 - p); grad = A.T @ (y - p); Hm = A.T @ (A * W[:, None]) + 1e-6 * np.eye(A.shape[1])
        b += np.linalg.solve(Hm, grad)
    return b
def ll(off, Zf, y, b):
    eta = off + np.c_[Zf, np.ones(len(y))] @ b
    return float(np.mean(y * eta - np.logaddexp(0, eta)))
def fit_lr(A, y, ridge=1e-6):
    A = np.c_[A, np.ones(len(y))]; w = np.zeros(A.shape[1])
    for _ in range(100):
        eta = np.clip(A @ w, -30, 30); p = 1 / (1 + np.exp(-eta)); W = p * (1 - p)
        w += np.linalg.solve(A.T @ (A * W[:, None]) + ridge * np.eye(A.shape[1]), A.T @ (y - p))
    return w
def ll_lin(A, y, w):
    eta = np.c_[A, np.ones(len(y))] @ w
    return float(np.mean(y * eta - np.logaddexp(0, eta)))
res = {k: [] for k in ("in", "oof", "recal", "ll_in", "ll_oof", "ll_recal", "slope")}
for seed in range(200):
    rng = np.random.default_rng(seed)
    X, Z, h, g = simulate(rng, 12, 10, 25)          # small training set: 12 people x 10 events
    Xt, Zt, ht, gt = simulate(rng, 200, 10, 25)     # large independent test population
    imp = LogisticRegression(C=10.0, max_iter=5000).fit(X, h)
    off_in = imp.decision_function(X)
    off_oof = np.zeros(len(h))
    for tr, te in GroupKFold(n_splits=4).split(X, h, g):
        m = LogisticRegression(C=10.0, max_iter=5000).fit(X[tr], h[tr]); off_oof[te] = m.decision_function(X[te])
    b_in = offset_fit(off_in, Z, h); b_oof = offset_fit(off_oof, Z, h)
    w = fit_lr(np.c_[off_oof, Z], h)                # free slope on the impact logit (recalibration) + Z
    off_t = imp.decision_function(Xt)
    res["in"].append(b_in[0]); res["oof"].append(b_oof[0]); res["recal"].append(w[1]); res["slope"].append(w[0])
    res["ll_in"].append(ll(off_t, Zt, ht, b_in)); res["ll_oof"].append(ll(off_t, Zt, ht, b_oof))
    res["ll_recal"].append(ll_lin(np.c_[off_t, Zt], ht, w))
med = {k: float(np.median(v)) for k, v in res.items()}
out.update({"leak_" + k: v for k, v in med.items()})
print("3. leakage (synthetic, 200 runs, train 12 people x 10 events, 26 impact features, true Z coefficient 1.0):")
print("   fixed offset, in-sample impact logit : Z coef %.3f, test log-lik %.4f" % (med["in"], med["ll_in"]))
print("   fixed offset, out-of-fold impact logit: Z coef %.3f, test log-lik %.4f" % (med["oof"], med["ll_oof"]))
print("   out-of-fold logit with fitted slope   : Z coef %.3f, slope %.3f, test log-lik %.4f"
      % (med["recal"], med["slope"], med["ll_recal"]))

# ---------------------------------------------------------------- 4. clipping and decay
lo_c, hi_c = -4.0, 4.0
items = [3.5, 2.0, -3.0]                       # impact, post at 10 s, post update at 20 s (raw)
indep = sum(min(max(v, lo_c), hi_c) for v in items)
cum_items = clip_cumulative(items[0], items[1:], lo_c, hi_c)
print("4a. raw sum %.2f; per-item clip sum %.2f; cumulative clip items %s sum %.2f"
      % (sum(items), indep, [round(v, 3) for v in cum_items], sum(cum_items)))
big = [5.0, -3.0]
print("4b. per-item clip of [5,-3] to +-4 gives %.1f but clip of the sum is %.1f"
      % (sum(min(max(v, lo_c), hi_c) for v in big), min(max(sum(big), lo_c), hi_c)))
tau = 60.0
ages = [20.0, 10.0]   # impact 20 s old, post 10 s old at decision time
dec = 3.0 * math.exp(-ages[0] / tau) + (-2.0) * math.exp(-ages[1] / tau)
print("4c. per-item decay of impact +3 (age 20 s) and post -2 (age 10 s), tau 60 s: %.4f (undecayed sum 1.0, "
      "same-age decay %.4f)" % (dec, 1.0 * math.exp(-ages[0] / tau)))
out["decay_item"] = dec

# ---------------------------------------------------------------- 5. H -> E conversion
def lr_e(lr_h, a, b):
    return (a * lr_h + (1 - a)) / (b * lr_h + (1 - b))
print("5. LR_E as LR_H -> inf is a/b; examples (a,b)=(0.6,0.05): LR_H=1 ->%.3f, 10 ->%.3f, 1000 ->%.3f, limit %.1f"
      % (lr_e(1, .6, .05), lr_e(10, .6, .05), lr_e(1000, .6, .05), .6 / .05))
print("   LR_H -> 0 limit (1-a)/(1-b) = %.4f" % ((1 - .6) / (1 - .05)))

# ---------------------------------------------------------------- 6. conservative bin LR bound
def cp_upper(k, n, alpha):
    return 1.0 if k == n else beta.ppf(1 - alpha, k + 1, n - k)
def cp_lower(k, n, alpha):
    return 0.0 if k == 0 else beta.ppf(alpha, k, n - k + 1)
for (k1, n1, k0, n0) in [(45, 50, 0, 500), (45, 50, 5, 500), (10, 12, 0, 40)]:
    a = 0.025   # two one-sided 2.5% bounds -> joint >= 95% (Bonferroni)
    lb = cp_lower(k1, n1, a) / cp_upper(k0, n0, a)
    print("6. bin with %d/%d falls and %d/%d ADL: point LR %s, 95%% lower bound %.2f (ln %.3f)"
          % (k1, n1, k0, n0, "inf" if k0 == 0 else "%.2f" % ((k1 / n1) / (k0 / n0)), lb, math.log(lb)))
    out["lr_lb_%d_%d_%d_%d" % (k1, n1, k0, n0)] = lb

# ---------------------------------------------------------------- 7. jerk: v1 vs fixed lag on TV04 / TV08
for name in ("TV04_single_impulse", "TV08_impulse_irregular_sampling"):
    samples, ticks, _ = mv.vectors[name]
    p = run_v1(samples, 8 * G0, end_tick_ns=31 * NS, ticks=ticks)
    j1 = p.events[0].features.get("jerk_peak_g_per_s")
    S = [Sample(t, x, y, z, math.sqrt(x * x + y * y + z * z) / G0, False) for (t, x, y, z) in samples
         if all(math.isfinite(v) for v in (x, y, z))]
    S2 = []
    for s_ in S:
        if not S2 or s_.t > S2[-1].t:
            S2.append(s_)
    jt = fixed_lag_jerk(S2, 5 * NS, tau_s=0.05)
    k = [i for i, s_ in enumerate(S2) if s_.t == 5 * NS][0]
    dt_prev = (S2[k].t - S2[k - 1].t) / 1e6
    print("7. %s: v1 jerk %.1f g/s (interval before peak %.2f ms); fixed-lag J_50ms %.1f g/s"
          % (name, j1, dt_prev, jt))

# ---------------------------------------------------------------- 8. vector stillness under rotation
L = 1.0   # rad turned within one 1 s block at 1 rad/s
cont = math.sqrt(1 - (math.sin(L / 2) / (L / 2)) ** 2)
N = 50; d = L / N
disc = math.sqrt(1 - (math.sin(N * d / 2) / (N * math.sin(d / 2))) ** 2)
print("8. sigma_vec for 1 rad/s rotation over 1 s: continuous %.5f g, 50 samples %.5f g; sigma_m = 0"
      % (cont, disc))
out["sigvec_cont"] = cont; out["sigvec_disc"] = disc
w_min = None
for w in np.arange(0.01, 2.0, 0.001):
    if math.sqrt(1 - (math.sin(w / 2) / (w / 2)) ** 2) >= 0.03:
        w_min = w; break
w_act = None
for w in np.arange(0.01, 4.0, 0.001):
    if math.sqrt(1 - (math.sin(w / 2) / (w / 2)) ** 2) >= 0.15:
        w_act = w; break
print("   slowest steady rotation (1 s block) that is no longer 'still': %.3f rad/s (%.1f deg/s); "
      "'active' from %.3f rad/s (%.1f deg/s)" % (w_min, math.degrees(w_min), w_act, math.degrees(w_act)))

# ---------------------------------------------------------------- 9. gravity filter discretisation
for dt in (0.005, 0.02, 0.1, 0.48):
    tau = 0.5
    a_exact = 1 - math.exp(-dt / tau); a_be = dt / (tau + dt); a_fixed = 0.02 / (tau + 0.02)
    print("9. dt=%.3f s tau=0.5: exact ZOH alpha %.4f, backward-Euler %.4f, fixed-50Hz %.4f"
          % (dt, a_exact, a_be, a_fixed))

# ---------------------------------------------------------------- 10. latency table
print("10. earliest item times after the first trigger sample t0 (margin 0.2 s, latency 0):")
for label, t in [("immediate at t0", 0.0), ("cluster close", 0.75 + 0.2),
                 ("checkpoint 1 (t_p+10 s)", 10.0 + 0.2), ("full horizon (t_p+20 s)", 20.0 + 0.2)]:
    print("    %-26s +%.2f s (t_p = t0 case)" % (label, t))
