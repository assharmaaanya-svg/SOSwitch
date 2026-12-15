#!/usr/bin/env python3
"""E3 notification-delivery analysis (architecture Part XVII; protocol in
docs/experiments/e3-protocol.md). Standard library only.

    python3 -I backend/e3/analyse_e3.py <run-dir>/trials.json [--timesync samples.json]

TARGETS, not results: median <= 5 s, P90 <= 15 s, zero lost, over 50 sends. Nothing this
script prints is a measured result unless trials.json came from a real run on physical
phones; a dry run's file says "dryRun": true and the report says so first.

The primary measure uses NO cross-device clock comparison:

    U = serverReceivedAt - dispatchedAt     both on the SERVER's clock
    H = uploadElapsed - receivedElapsed     both on the PHONE's elapsedRealtime
    L = U - H

U is the time from dispatch to the receipt reaching the server. It includes the true
delivery latency, the time the phone held the receipt before uploading (H) and the
upload's network transit. L removes H, so

    true delivery latency <= L

L is an UPPER BOUND: conservative, so a target met by L is met by the true latency. The
secondary estimate, which needs a clock-offset probe, is reported separately and never
substituted for L.

A trial with no receipt is LOST. Lost trials are not dropped from the percentiles: they
enter as +infinity, so the median and P90 are over EVERY send, and losses can only make
them worse. A percentile that falls on a lost trial is reported as "not reached".
"""
import json
import math
import sys

TARGET_MEDIAN_MS = 5000
TARGET_P90_MS = 15000
TARGET_LOST = 0
INF = math.inf


def percentile(values, p):
    """Linear interpolation between order statistics, h = p(n-1), zero-based: the same
    rule as ResponseTimeCalibration.percentile in the Android app. Infinite values sort
    last; any interpolation that touches one is infinite."""
    if not values:
        return None
    x = sorted(values)
    h = p * (len(x) - 1)
    i, j = math.floor(h), math.ceil(h)
    if i == j:
        return x[i]
    if x[j] == INF:
        return INF
    return x[i] + (h - i) * (x[j] - x[i])


def wilson(k, n, z=1.959964):
    """Wilson score interval for a proportion k/n."""
    if n == 0:
        return (None, None)
    p = k / n
    d = 1 + z * z / n
    c = (p + z * z / (2 * n)) / d
    w = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return (max(0.0, c - w), min(1.0, c + w))


def zero_event_upper(n, alpha=0.05):
    """Exact one-sided upper bound on a rate when 0 of n events occurred: 1 - alpha^(1/n).
    The rule of three, 3/n, approximates it."""
    return 1 - alpha ** (1 / n) if n else None


def classify(t):
    fcm = t.get("fcm") or {}
    r = t.get("receipt")
    if fcm.get("transportError"):
        status = "transport_error"
    elif (fcm.get("accepted") or 0) == 0:
        status = "fcm_refused"
    elif r is None:
        status = "lost"
    else:
        status = "received"
    out = {"trialId": t.get("trialId"), "index": t.get("index"), "status": status}
    if r is not None:
        u = r["serverReceivedAtMs"] - t["dispatchedAtMs"]
        h = r["uploadElapsedMs"] - r["receivedElapsedMs"]
        out.update(U=u, H=h, L=u - h, posted=r.get("notificationPosted"),
                   postDelay=None if r.get("postedElapsedMs") is None else r["postedElapsedMs"] - r["receivedElapsedMs"],
                   deviceIdle=r.get("deviceIdle"), powerSave=r.get("powerSave"),
                   receivedWallMs=r.get("receivedWallMs"))
    out["fcmReturnMs"] = (fcm.get("returnedAtMs") - t["dispatchedAtMs"]) if fcm.get("returnedAtMs") else None
    out["duplicates"] = t.get("duplicateReceipts", 0)
    return out


def offset_from(samples):
    """Cristian's method on the probe with the smallest round trip.
    Each sample: {"t0": deviceWallBefore, "server": serverMs, "t3": deviceWallAfter}.
    Returns (theta, uncertainty): server_time ~= device_wall + theta, +/- uncertainty."""
    best = min(samples, key=lambda s: s["t3"] - s["t0"])
    rtt = best["t3"] - best["t0"]
    return best["server"] - (best["t0"] + best["t3"]) / 2, rtt / 2


def fmt(ms):
    if ms is None:
        return "n/a"
    if ms == INF:
        return "not reached (falls on a send with no receipt)"
    return f"{ms / 1000:.3f} s"


def analyse(doc, timesync=None):
    trials = doc["trials"]
    rows = [classify(t) for t in trials]
    n = len(rows)
    counts = {s: sum(1 for r in rows if r["status"] == s) for s in ("received", "lost", "fcm_refused", "transport_error")}
    not_received = n - counts["received"]
    l_all = [r["L"] if r["status"] == "received" else INF for r in rows]
    l_recv = [r["L"] for r in rows if r["status"] == "received"]
    res = {
        "n": n, "counts": counts, "notReceived": not_received,
        "median_all": percentile(l_all, 0.5), "p90_all": percentile(l_all, 0.9),
        "median_received": percentile(l_recv, 0.5), "p90_received": percentile(l_recv, 0.9),
        "max_received": max(l_recv) if l_recv else None,
        "negativeL": sum(1 for v in l_recv if v < 0),
        "rows": rows,
    }
    res["loss_wilson"] = wilson(not_received, n)
    res["loss_zero_upper"] = zero_event_upper(n) if not_received == 0 else None
    res["meets"] = {
        "median": res["median_all"] is not None and res["median_all"] <= TARGET_MEDIAN_MS,
        "p90": res["p90_all"] is not None and res["p90_all"] <= TARGET_P90_MS,
        "lost": not_received <= TARGET_LOST,
    }
    if timesync:
        theta, unc = offset_from(timesync)
        est = [r["receivedWallMs"] + theta - t["dispatchedAtMs"]
               for r, t in zip(rows, trials) if r["status"] == "received" and r.get("receivedWallMs") is not None]
        res["secondary"] = {"theta": theta, "uncertainty": unc, "median": percentile(est, 0.5), "p90": percentile(est, 0.9)}
    return res


def report(doc, res):
    out = []
    p = out.append
    if doc.get("dryRun"):
        p("*** DRY RUN: nothing was sent to a phone. These numbers measure NOTHING about delivery. ***\n")
    p(f"E3 run {doc.get('runId')}  project={doc.get('project')}  transport={doc.get('transport')}")
    p(f"sends {res['n']} (target 50)  received {res['counts']['received']}  lost {res['counts']['lost']}  "
      f"FCM refused {res['counts']['fcm_refused']}  transport errors {res['counts']['transport_error']}")
    p("")
    p("PRIMARY  L = (server receipt - server dispatch) - phone hold;  an UPPER BOUND on delivery latency")
    p(f"  over ALL sends, lost = +inf:   median {fmt(res['median_all'])}   P90 {fmt(res['p90_all'])}")
    p(f"  over received only:          median {fmt(res['median_received'])}   P90 {fmt(res['p90_received'])}   max {fmt(res['max_received'])}")
    if res["negativeL"]:
        p(f"  WARNING: {res['negativeL']} trial(s) with L < 0, which is impossible: check the receipt fields.")
    lo, hi = res["loss_wilson"]
    p("")
    p(f"NOT RECEIVED {res['notReceived']}/{res['n']}   Wilson 95% for the loss rate: [{lo:.3f}, {hi:.3f}]")
    if res["loss_zero_upper"] is not None:
        p(f"  zero lost: the loss rate is still only bounded by {res['loss_zero_upper']:.3f} (exact 95%; rule of three {3 / res['n']:.3f})")
    p("")
    p("AGAINST THE TARGETS (all sends; meeting them with an upper bound means the true latency meets them too)")
    p(f"  median <= 5 s : {'MET' if res['meets']['median'] else 'NOT MET'}")
    p(f"  P90    <= 15 s: {'MET' if res['meets']['p90'] else 'NOT MET'}")
    p(f"  zero lost     : {'MET' if res['meets']['lost'] else 'NOT MET'}")
    if res["n"] < 50:
        p(f"  NOTE: {res['n']} sends, fewer than the 50 the protocol requires; this cannot complete E3.")
    if "secondary" in res:
        s = res["secondary"]
        p("")
        p(f"SECONDARY (clock-offset corrected, NOT used for the targets): offset {s['theta']:.0f} ms +/- {s['uncertainty']:.0f} ms")
        p(f"  median {fmt(s['median'])}   P90 {fmt(s['p90'])}")
    p("")
    idle = [r.get("deviceIdle") for r in res["rows"] if r["status"] == "received"]
    p(f"CONDITIONS (as reported by the phone): device idle true {idle.count(True)}, false {idle.count(False)}, not reported {idle.count(None)}")
    notposted = sum(1 for r in res["rows"] if r["status"] == "received" and r.get("posted") is False)
    dup = sum(r["duplicates"] for r in res["rows"])
    p(f"  receipts without a posted notification: {notposted}   duplicate receipts: {dup}")
    if idle.count(True) < len(idle):
        p("  WARNING: not every received trial reports Doze (device idle). E3 is defined IN Doze.")
    p("")
    p("PER TRIAL  index status  L(s)  U(s)  hold(s)  idle")
    for r in res["rows"]:
        if r["status"] == "received":
            p(f"  {r['index']:>3} received {r['L'] / 1000:8.3f} {r['U'] / 1000:8.3f} {r['H'] / 1000:8.3f}  {r.get('deviceIdle')}")
        else:
            p(f"  {r['index']:>3} {r['status']}")
    return "\n".join(out)


def main(argv):
    if not argv or argv[0].startswith("-"):
        print(__doc__)
        return 2
    with open(argv[0], encoding="utf-8") as f:
        doc = json.load(f)
    ts = None
    if "--timesync" in argv:
        with open(argv[argv.index("--timesync") + 1], encoding="utf-8") as f:
            ts = json.load(f)
    print(report(doc, analyse(doc, ts)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
