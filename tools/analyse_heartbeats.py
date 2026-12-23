#!/usr/bin/env python3
"""
Analyse SOSwitch heartbeat CSVs retrieved from a device.

Usage:  python3 -I tools/analyse_heartbeats.py <directory-of-csvs>
                [--tz-offset 4] [--planned-minutes 30]
                [--exit-info FILE] [--window-minutes W]

--exit-info reads a saved `adb shell dumpsys activity exit-info com.soswitch.app` dump
and reports SERVICE SURVIVAL TIME for each session, as declared in Amendment A of
docs/experiments/repeat-protocol-007-008.md. --window-minutes reports each session's
sleep fraction at its first heartbeat at or after W minutes of elapsed time, so that two arms
that survived for different lengths of time are compared over the same window.

--planned-minutes declares the PLANNED duration, which is protocol metadata and is not
in the file. It fixes the denominator for completeness BEFORE the data is seen, which is
the point: Experiment 006 looked like 100% completeness only because the denominator was
silently taken from the recorded span rather than from the 30 minutes that were planned.
Against the planned denominator it was 6 of 31, or 19.4%.

Reads all three schema generations by COLUMN COUNT, since the columns are append-only
and the original seven never move:

  generation 1,  4 columns : experiments 001-003
      timestamp,heartbeat,uptime_seconds,motion_samples
  generation 2,  7 columns : experiments 004-006, adds the dual clock
      + elapsed_ms,awake_ms,sleep_ms
  generation 3, self-declaring : from 12 December 2026, adds the TEST CONDITION.
      Identified by its FIRST COLUMN being `schema_version`, so later revisions can add
      columns without this script having to guess from a count. Adds identity
      (session_id, session_label, app_version, boot_id), heartbeat scheduling
      (hb_expected_ms, hb_actual_ms, hb_delay_ms), wake lock (lock_requested, lock_held
      and its acquire/release times), the power environment (screen_on, charging,
      battery_pct, power_save, device_idle, ignoring_battery_optimisations) and sensor
      delivery (requested_delay_us, sensor_events, sensor_gap_count and the interval
      distribution sensor_dt_min/median/p95/max_ns, plus truncation and out-of-order
      counts). A companion transitions-<uuid>.csv records power-state changes as they
      happen rather than only at 60-second snapshots.
  generation 4, self-declaring : from 12 December 2026, splits the sensor rate request.

VERSION 3 HAS ONE DEFECT, and a v3 file must be read with it in mind. Its
`requested_delay_us` column does NOT hold microseconds: it holds
SensorManager.SENSOR_DELAY_GAME, whose value is the MODE CONSTANT 1. Version 4 splits
the two, `requested_delay_mode` for the constant and `requested_delay_us` for the
documented period of that mode (GAME = 20000 us). Only one throwaway diagnostic file
was ever written as v3. Nothing here computes from either column -- the requested rate
is a hint, never the achieved one, and the achieved intervals are the sensor_dt_*
columns -- so the defect changes no figure this script reports.

Generation 3 exists because Experiment 006 was inconclusive: it recorded zero deep
sleep but nothing about whether the wake lock was held or the screen was on, so the
result could not be attributed. See docs/experiments/006-partial-wake-lock.md.

This script reports measurements. It draws no conclusion about emergency detection,
and heartbeat coverage is NOT evidence of sensing coverage: a delivered heartbeat says
the handler ran, not that anything was observed.
"""
import csv, datetime as dt, glob, os, re, sys

HB_NOMINAL_S = 60.0


def generation(fieldnames):
    """
    Schema generation. From version 3 onward the file says so itself in its first
    column; earlier generations predate that and are identified by column count.
    """
    if fieldnames and fieldnames[0] == "schema_version":
        return None  # read it from the data
    return {4: 1, 7: 2}.get(len(fieldnames), 0)


def load(path):
    with open(path, newline="") as fh:
        reader = csv.DictReader(fh)
        rows = [dict(r) for r in reader]
        fields = reader.fieldnames or []
    gen = generation(fields)
    if gen is None:
        gen = int(rows[0]["schema_version"]) if rows else 3

    # an empty field means not measured and becomes None rather than 0, because reading
    # unknown as no is the mistake that made experiment 006 look better than it was
    text = {"timestamp", "wall_timestamp", "session_id", "session_label",
            "app_version", "transition", "value"}
    for r in rows:
        for k, v in list(r.items()):
            if k in text:
                continue
            r[k] = int(v) if v not in (None, "") else None
    return rows, gen, fields


def wall(ts):
    return dt.datetime.fromisoformat(ts.replace("Z", "+00:00"))


# under amendment A a termination record belongs to a session only when it falls within two
# heartbeat intervals after the last row, since a live process would have written the next
# heartbeat within 60 s. this rule was declared before any 007 or 008 data existed
MATCH_WINDOW_S = 120.0


def load_exit_info(path, tz):
    """
    Parse a saved exit-info dump into records, oldest first. exit-info prints DEVICE-LOCAL
    time with no zone, so it is shifted by the declared UTC offset; a wrong offset would
    move every survival time by whole hours, which is why the protocol records it.
    """
    records, cur = [], None
    ts_re = re.compile(r"timestamp=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d+) pid=(\d+)")
    rs_re = re.compile(r"reason=(\d+) \(([^)]*)\)(?: subreason=(\d+))?")
    im_re = re.compile(r"importance=(\d+)")
    for line in open(path, encoding="utf-8", errors="replace"):
        m = ts_re.search(line)
        if m:
            local = dt.datetime.strptime(m.group(1), "%Y-%m-%d %H:%M:%S.%f")
            utc = (local - dt.timedelta(hours=tz)).replace(tzinfo=dt.timezone.utc)
            cur = {"utc": utc, "local": m.group(1), "pid": int(m.group(2)),
                   "reason": None, "reason_text": "", "subreason": None, "importance": None}
            records.append(cur)
            continue
        if cur is None:
            continue
        m = rs_re.search(line)
        if m and cur["reason"] is None:
            cur["reason"] = int(m.group(1))
            cur["reason_text"] = m.group(2)
            cur["subreason"] = int(m.group(3)) if m.group(3) else None
        m = im_re.search(line)
        if m and cur["importance"] is None:
            cur["importance"] = int(m.group(1))
    return sorted(records, key=lambda r: r["utc"])


def load_transitions(heartbeat_path):
    """The companion transitions log of a generation-3+ session, or None."""
    name = os.path.basename(heartbeat_path)
    if not name.startswith("heartbeat-"):
        return None
    tpath = os.path.join(os.path.dirname(heartbeat_path),
                         "transitions-" + name[len("heartbeat-"):])
    if not os.path.exists(tpath):
        return None
    with open(tpath, newline="") as fh:
        return [dict(r) for r in csv.DictReader(fh)]


def report_survival(name, rows, ts_col, transitions, exits, warnings):
    """Service survival time, Amendment A. Reports what is known and nothing more."""
    start = wall(rows[0][ts_col])
    if transitions:
        starts = [t for t in transitions if t["transition"] == "session_start"]
        if starts:
            start = wall(starts[0]["wall_timestamp"])
    last = wall(rows[-1][ts_col])
    span_min = (last - start).total_seconds() / 60.0

    stopped = transitions is not None and any(
        t["transition"] == "session_stop" for t in transitions)
    match = next((r for r in exits
                  if last <= r["utc"] <= last + dt.timedelta(seconds=MATCH_WINDOW_S)), None)

    def since(kind, value):
        if not transitions:
            return None
        ev = [t for t in transitions if t["transition"] == kind and t["value"] == value]
        return wall(ev[-1]["wall_timestamp"]) if ev else None

    if stopped:
        stop = [t for t in transitions if t["transition"] == "session_stop"][-1]
        at = (wall(stop["wall_timestamp"]) - start).total_seconds() / 60.0
        print(f"    SURVIVAL: STOPPED (session_stop logged) -- right-censored, "
              f"survived AT LEAST {at:.2f} min")
        return
    if match is None:
        why = ("no transitions log, so a planned Stop cannot be told apart"
               if transitions is None else "no session_stop and no termination record")
        print(f"    SURVIVAL: UNKNOWN -- {why} within {MATCH_WINDOW_S:.0f} s of the last "
              f"row; survived AT LEAST {span_min:.2f} min (the recorded span)")
        return

    surv = (match["utc"] - start).total_seconds() / 60.0
    if match["reason"] == 13:
        status = "KILLED BY SYSTEM"
    else:
        status = "OTHER TERMINATION"
        warnings.append(f"{name}: terminated by reason={match['reason']} "
                        f"({match['reason_text']}) -- a protocol deviation under Amendment A, "
                        f"not a measured survival time")
    print(f"    SURVIVAL: {status} at {surv:.2f} min | exit {match['local']} local, "
          f"pid {match['pid']}, reason={match['reason']} ({match['reason_text']}), "
          f"subreason={match['subreason']}, importance={match['importance']}")
    print(f"              {(match['utc'] - last).total_seconds():.1f} s after the last "
          f"heartbeat row")
    for kind, value, label in (("screen", "0", "last screen-off"),
                               ("power", "0", "last unplug")):
        t = since(kind, value)
        if t is not None and t <= match["utc"]:
            print(f"              {(match['utc'] - t).total_seconds() / 60.0:.2f} min after "
                  f"the {label} (descriptive only)")


def describe(path, tz, warnings, planned_minutes=None, exits=None, window_minutes=None):
    rows, gen, fields = load(path)
    name = os.path.basename(path)
    if "transition" in fields:
        print(f"\n--- {name}\n    transition log, {len(rows)} event(s)")
        for r in rows:
            print(f"      seq {r['event_seq']:>3} at {r['elapsed_ms']:>9} ms  "
                  f"{r['transition']} = {r['value']}")
        return
    if gen == 0:
        warnings.append(f"{name}: UNRECOGNISED schema, {len(fields)} columns -- skipped")
        return
    if not rows:
        warnings.append(f"{name}: header only, no data rows")
        return

    ts_col = "wall_timestamp" if "wall_timestamp" in fields else "timestamp"
    start = wall(rows[0][ts_col])
    last = rows[-1]
    span = (wall(last[ts_col]) - start).total_seconds()
    local = (start + dt.timedelta(hours=tz)).strftime("%Y-%m-%d %H:%M:%S")
    label = rows[0].get("session_label") or ("-" if gen < 3 else "unlabelled")

    print(f"\n--- {name}")
    print(f"    schema generation {gen} ({len(fields)} columns) | label: {label}")
    print(f"    start {local} (tz+{tz}) | span {span:.1f} s | rows {len(rows)}")

    if len(rows) < 2:
        print("    single row: nothing to measure between heartbeats")
        if exits is not None:
            report_survival(name, rows, ts_col, load_transitions(path), exits, warnings)
        return

    gaps = []
    print(f"    {'hb':>3} {'gap s':>9} {'d.samples':>9} {'Hz':>7}", end="")
    if gen >= 2:
        print(f" {'d.sleep ms':>10}", end="")
    if gen >= 3:
        print(f" {'lock':>4} {'scrn':>4} {'chg':>3} {'bat%':>4} {'idle':>4}"
              f" {'hb lag':>7} {'max dt ns':>12}", end="")
    print()
    for i in range(1, len(rows)):
        a, b = rows[i - 1], rows[i]
        g = (wall(b[ts_col]) - wall(a[ts_col])).total_seconds()
        gaps.append(g)
        ds = b["motion_samples"] - a["motion_samples"]
        print(f"    {b['heartbeat']:>3} {g:>9.3f} {ds:>9} {ds / g:>7.2f}", end="")
        if gen >= 2:
            print(f" {b['sleep_ms'] - a['sleep_ms']:>10}", end="")
        if gen >= 3:
            fmt = lambda v: "?" if v is None else str(v)
            print(f" {fmt(b['lock_held']):>4} {fmt(b['screen_on']):>4}"
                  f" {fmt(b['charging']):>3} {fmt(b['battery_pct']):>4}"
                  f" {fmt(b['device_idle']):>4} {fmt(b['hb_delay_ms']):>7}"
                  f" {fmt(b['sensor_dt_max_ns']):>12}", end="")
        print()

    nominal = 1 + int(span // HB_NOMINAL_S)
    print(f"    nominal span {(last['heartbeat'] - 1):g} min (heartbeat {last['heartbeat']}"
          f" - 1, x 60 s) -- the value to pass as --window-minutes if this is the shorter arm")
    print(f"    heartbeats {len(rows)}/{nominal} within the RECORDED span"
          f" = {100.0 * len(rows) / nominal:.1f}%"
          f" | longest gap {max(gaps):.3f} s"
          f" | {last['motion_samples'] / span:.2f} callbacks/elapsed s")

    # completeness over the recorded span says whether the handler kept up while logging, and
    # over the planned span whether the experiment happened at all. 006 showed how far apart
    # those can be
    if planned_minutes:
        planned_s = planned_minutes * 60.0
        planned_nominal = 1 + int(planned_s // HB_NOMINAL_S)
        pct_planned = 100.0 * len(rows) / planned_nominal
        print(f"    against the PLANNED {planned_minutes} min: {len(rows)}/{planned_nominal}"
              f" = {pct_planned:.1f}% | recorded {span:.0f} s of {planned_s:.0f} s"
              f" = {100.0 * span / planned_s:.1f}%")
        if span < 0.95 * planned_s:
            warnings.append(
                f"{name}: PREMATURE TERMINATION -- recorded {span:.0f} s of a planned "
                f"{planned_s:.0f} s ({100.0 * span / planned_s:.1f}%). The CSV records no "
                f"stop reason; check `adb shell dumpsys activity exit-info "
                f"com.soswitch.app` and the transitions file. Recorded observations are "
                f"NOT the same as service runtime.")

    if gen >= 2:
        e, aw, sl = last["elapsed_ms"], last["awake_ms"], last["sleep_ms"]
        print(f"    elapsed {e} | awake {aw} | sleep {sl} ({100.0 * sl / e:.1f}% asleep)"
              f" | {last['motion_samples'] / (aw / 1000.0):.2f} callbacks/awake s")
        if aw + sl - e != 0:
            warnings.append(f"{name}: clock identity awake+sleep-elapsed = {aw + sl - e} ms")

    if gen >= 3:
        # this is why the newer schema exists, to say plainly whether the run was valid
        print(f"    label {rows[0]['session_label']} | app {rows[0]['app_version']}"
              f" | boot_id {rows[0]['boot_id']}"
              f" | lock requested {rows[0]['lock_requested']}")
        delays = [r["hb_delay_ms"] for r in rows if r["hb_delay_ms"] is not None]
        if delays:
            sd = sorted(delays)
            print(f"    heartbeat scheduling delay: median {pct(sd, 0.5):.0f} ms"
                  f" | p95 {pct(sd, 0.95):.0f} ms | max {max(sd)} ms")
        dts = [r["sensor_dt_max_ns"] for r in rows if r["sensor_dt_max_ns"] is not None]
        if dts:
            print(f"    largest sensor gap in any interval: {max(dts) / 1e6:.1f} ms")
        if any(r.get("sensor_dt_truncated") for r in rows):
            warnings.append(f"{name}: sensor interval buffer TRUNCATED in at least one "
                            f"interval -- median and p95 describe the retained subset, "
                            f"not the whole interval")
        ooo = sum(r["sensor_out_of_order"] or 0 for r in rows)
        if ooo:
            warnings.append(f"{name}: {ooo} out-of-order or duplicate sensor timestamps")
        lock = [r["lock_held"] for r in rows[1:]]
        scrn = [r["screen_on"] for r in rows[1:]]
        chg = [r["charging"] for r in rows[1:]]
        bats = [r["battery_pct"] for r in rows if r["battery_pct"] is not None]
        # time since boot cannot decrease without a reboot, while boot_id comes from the wall
        # clock and can shift without one, so the two are checked against each other
        boots = [r["hb_actual_ms"] for r in rows]
        boot_ids = {r["boot_id"] for r in rows if r["boot_id"] is not None}
        if len(boot_ids) > 1:
            warnings.append(f"{name}: boot_id CHANGED within the session {sorted(boot_ids)} "
                            f"-- either a reboot or a wall-clock adjustment; "
                            f"cross-check against hb_actual_ms")
        print(f"    CONDITION: lock held {sum(1 for x in lock if x)}/{len(lock)} rows"
              f" | screen on {sum(1 for x in scrn if x)}/{len(scrn)}"
              f" | on power {sum(1 for x in chg if x)}/{len(chg)}")
        if bats:
            print(f"    battery {bats[0]}% -> {bats[-1]}% (change {bats[-1] - bats[0]:+d} pp)")
        if any(x for x in scrn):
            warnings.append(f"{name}: SCREEN WAS ON during the run -- a locked-device "
                            f"result cannot be claimed")
        if any(x for x in chg):
            warnings.append(f"{name}: DEVICE WAS ON POWER during the run -- an unplugged "
                            f"result cannot be claimed, and no battery figure is valid")
        requested = rows[0]["lock_requested"]
        if requested and not all(lock):
            warnings.append(f"{name}: wake lock was REQUESTED but not held for every "
                            f"heartbeat ({sum(1 for x in lock if x)}/{len(lock)}) -- "
                            f"check the 40-minute timeout")
        if any(x is None for x in lock):
            warnings.append(f"{name}: wake-lock state UNMEASURED in at least one "
                            f"heartbeat -- not the same as 'not held'")
        idle = [r["device_idle"] for r in rows]
        if any(x for x in idle):
            print(f"    device reported Doze/idle in "
                  f"{sum(1 for x in idle if x)}/{len(idle)} heartbeats")
        elif all(x is None for x in idle):
            warnings.append(f"{name}: device idle state UNMEASURED throughout -- the "
                            f"platform did not report it; this is not 'never idle'")
        for i in range(1, len(boots)):
            if boots[i] is not None and boots[i - 1] is not None and boots[i] < boots[i - 1]:
                warnings.append(f"{name}: REBOOT between heartbeats "
                                f"{rows[i - 1]['heartbeat']} and {rows[i]['heartbeat']} "
                                f"(monotonic since-boot fell "
                                f"{boots[i - 1]} -> {boots[i]})")

    if window_minutes is not None and gen >= 2:
        w, reached = window_row(rows, window_minutes)
        if w is not None:
            over_s = w["elapsed_ms"] / 1000.0 - window_minutes * 60.0
            print(f"    WINDOW {window_minutes:g} min (elapsed): heartbeat {w['heartbeat']}, "
                  f"measured {w['elapsed_ms'] / 60000.0:.3f} min "
                  f"({over_s:+.3f} s from the cut) | "
                  f"sleep {w['sleep_ms']} of {w['elapsed_ms']} ms = "
                  f"{100.0 * w['sleep_ms'] / w['elapsed_ms']:.2f}% asleep")
            st = window_stats(rows, w)
            print(f"    WINDOW detail: {st['heartbeats']} heartbeats | max heartbeat delay "
                  f"{fmt(st['max_delay_ms'])} ms | max sensor gap {fmt(st['max_sensor_gap_ms'])} ms"
                  f" | exempt in {st['exempt_rows']} of {st['rows_after_first']} rows")
            if not reached:
                warnings.append(f"{name}: does not reach the {window_minutes:g}-min comparison "
                                f"window -- its windowed figure is its last heartbeat, at "
                                f"{w['elapsed_ms'] / 60000.0:.3f} min")

    if exits is not None:
        report_survival(name, rows, ts_col, load_transitions(path), exits, warnings)


def window_row(rows, window_minutes):
    # sleep is only measured at a heartbeat, so the window ends at the first heartbeat at or
    # after the cut on elapsed time. counting heartbeats instead assumed they were on time,
    # which failed in 007 where heartbeat 11 arrived at 40.8 min. heartbeats are posted with
    # a delay and so never arrive early, which is why at or after is enough. a session that
    # ends before the cut returns its last heartbeat and reached is false
    cut_ms = window_minutes * 60000.0
    timed = [r for r in rows if r["elapsed_ms"] is not None]
    for r in timed:
        if r["elapsed_ms"] >= cut_ms:
            return r, True
    return (timed[-1], False) if timed else (None, False)


def window_stats(rows, end_row):
    # the first row describes the instant of start, not an interval, so delays and sensor
    # gaps are taken from the rows after it. an empty field stays unknown and is not a zero
    inside = [r for r in rows if r["heartbeat"] <= end_row["heartbeat"]]
    later = inside[1:]

    def worst(key, scale=1.0):
        vals = [r.get(key) for r in later if r.get(key) is not None]
        return max(vals) / scale if vals else None

    return {
        "heartbeats": len(inside),
        "max_delay_ms": worst("hb_delay_ms"),
        "max_sensor_gap_ms": worst("sensor_dt_max_ns", 1e6),
        "exempt_rows": sum(1 for r in later if r.get("ignoring_battery_optimisations") == 1),
        "rows_after_first": len(later),
    }


def pct(sorted_values, p):
    """Linear-interpolated percentile, the same convention the Kotlin side uses."""
    if not sorted_values:
        return float("nan")
    if len(sorted_values) == 1:
        return float(sorted_values[0])
    h = p * (len(sorted_values) - 1)
    lo, hi = int(h // 1), min(int(-(-h // 1)), len(sorted_values) - 1)
    if lo == hi:
        return float(sorted_values[lo])
    return sorted_values[lo] + (h - lo) * (sorted_values[hi] - sorted_values[lo])


def main():
    # every option takes one value and values are skipped explicitly, so an option's value is
    # never mistaken for the data directory
    opts, args, argv = {}, [], sys.argv[1:]
    i = 0
    while i < len(argv):
        if argv[i].startswith("--"):
            opts[argv[i]] = argv[i + 1] if i + 1 < len(argv) else None
            i += 2
        else:
            args.append(argv[i])
            i += 1
    tz = int(opts.get("--tz-offset", 4))
    planned = float(opts["--planned-minutes"]) if "--planned-minutes" in opts else None
    window = float(opts["--window-minutes"]) if "--window-minutes" in opts else None
    exits = load_exit_info(opts["--exit-info"], tz) if "--exit-info" in opts else None
    if not args:
        print(__doc__)
        return 1
    paths = sorted(glob.glob(os.path.join(args[0], "*.csv")))
    if not paths:
        print(f"no CSVs in {args[0]}")
        return 1
    print(f"SOSwitch heartbeat analysis — {len(paths)} file(s) in {args[0]}")
    warnings = []
    if exits is not None:
        print(f"Termination records read: {len(exits)} from {opts['--exit-info']} "
              f"(device time converted at UTC{tz:+d}; match window {MATCH_WINDOW_S:.0f} s).")
    if planned:
        print(f"Planned duration declared as {planned:g} minutes "
              f"(the completeness denominator, fixed before the data was read).")
    for p in paths:
        describe(p, tz, warnings, planned_minutes=planned, exits=exits,
                 window_minutes=window)
    print("\n" + "=" * 78)
    if warnings:
        print("WARNINGS — read these before quoting any figure")
        for w in warnings:
            print(f"  * {w}")
    else:
        print("No warnings raised.")
    print("\nHeartbeat coverage measures whether the handler ran. It is NOT sensing")
    print("coverage and NOT emergency detection accuracy.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
