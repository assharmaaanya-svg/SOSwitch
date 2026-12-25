"""Read, verify and analyse an X1 raw accelerometer recording.

    python3 -I tools/analyse_x1.py analyse <file.bin> [--json] [--gap-ms 100 250 1000]
    python3 -I tools/analyse_x1.py make-golden <out.bin>

The reader is written from the format description in X1Format.kt, not translated from the
Kotlin reader, so the two can check each other. Only the standard library is used.
"""
import argparse
import hashlib
import json
import math
import struct
import sys

FILE_MAGIC = b"SOSWX1\x00\x00"
BLOCK_MAGIC = b"BLK1"
FOOTER_MAGIC = b"END1"
FORMAT_VERSION = 1
RECORD = struct.Struct("<qqfff")
END_REASONS = {0: "stopped", 1: "size_cap_reached"}
G0 = 9.80665


# writing exists for the golden file and the tests; the phone is the only real writer
def encode(header_json, records, block_records, end_reason=0, refused=0, footer=True):
    js = header_json.encode("utf-8")
    head = FILE_MAGIC + struct.pack("<HI", FORMAT_VERSION, len(js)) + js
    out = bytearray(head)
    chain = hashlib.sha256(head).digest()
    blocks = 0
    for start in range(0, len(records), block_records):
        chunk = records[start:start + block_records]
        body = BLOCK_MAGIC + struct.pack("<II", blocks, len(chunk))
        body += b"".join(RECORD.pack(*r) for r in chunk)
        chain = hashlib.sha256(chain + body).digest()
        out += body + chain
        blocks += 1
    if footer:
        body = FOOTER_MAGIC + struct.pack("<IQQB", blocks, len(records), refused, end_reason)
        chain = hashlib.sha256(chain + body).digest()
        out += body + chain
    return bytes(out)


def read(data):
    result = {"integrity": None, "problem": None, "header": None, "format_version": None,
              "blocks": 0, "records": [], "end_reason": None, "refused": None}

    def done(integrity, problem=None):
        result["integrity"] = integrity
        result["problem"] = problem
        return result

    if data[:8] != FILE_MAGIC:
        return done("corrupt", "not an x1 file")
    if len(data) < 14:
        return done("corrupt", "file header cut off")
    version, length = struct.unpack_from("<HI", data, 8)
    result["format_version"] = version
    if 14 + length > len(data):
        return done("corrupt", "header length out of range")
    try:
        result["header"] = json.loads(data[14:14 + length].decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return done("corrupt", "header is not valid json")
    if version != FORMAT_VERSION:
        return done("corrupt", "unsupported format version %d" % version)
    pos = 14 + length
    chain = hashlib.sha256(data[:pos]).digest()

    while True:
        if pos == len(data):
            return done("truncated", "no footer")
        tag = data[pos:pos + 4]
        if len(tag) < 4:
            return done("truncated", "file ends inside a block")
        if tag == FOOTER_MAGIC:
            if len(data) - pos < 25 + 32:
                return done("truncated", "file ends inside the footer")
            body = data[pos:pos + 25]
            blocks, nrec, refused, reason = struct.unpack_from("<IQQB", body, 4)
            chain = hashlib.sha256(chain + body).digest()
            if data[pos + 25:pos + 57] != chain:
                return done("corrupt", "footer hash mismatch")
            if blocks != result["blocks"] or nrec != len(result["records"]):
                return done("corrupt", "footer counts disagree")
            if pos + 57 != len(data):
                return done("corrupt", "bytes after the footer")
            result["end_reason"] = END_REASONS.get(reason, "unknown_%d" % reason)
            result["refused"] = refused
            return done("complete")
        if tag != BLOCK_MAGIC:
            return done("corrupt", "bad block magic at byte %d" % pos)
        if len(data) - pos < 12:
            return done("truncated", "file ends inside a block header")
        index, count = struct.unpack_from("<II", data, pos + 4)
        if index != result["blocks"]:
            return done("corrupt", "block %d found where %d was expected" % (index, result["blocks"]))
        if count == 0:
            return done("corrupt", "block %d has no records" % index)
        end = pos + 12 + count * RECORD.size
        if end + 32 > len(data):
            return done("truncated", "file ends inside block %d" % index)
        chain = hashlib.sha256(chain + data[pos:end]).digest()
        if data[end:end + 32] != chain:
            return done("corrupt", "hash mismatch in block %d" % index)
        result["records"].extend(RECORD.iter_unpack(data[pos + 12:end]))
        result["blocks"] += 1
        pos = end + 32


# the same linear interpolation the rest of the project uses, h = p(n - 1) on sorted values
def percentile(sorted_values, p):
    if not sorted_values:
        return None
    h = p * (len(sorted_values) - 1)
    i = math.floor(h)
    j = math.ceil(h)
    return sorted_values[i] + (h - i) * (sorted_values[j] - sorted_values[i])


def stats(values):
    if not values:
        return None
    s = sorted(values)
    return {"n": len(s), "min": s[0], "median": percentile(s, 0.5),
            "p95": percentile(s, 0.95), "max": s[-1]}


def analyse(parsed, gap_limits_ms=(100, 250, 1000), batch_arrival_ms=1.0):
    recs = parsed["records"]
    header = parsed["header"] or {}
    report = {
        "integrity": parsed["integrity"], "problem": parsed["problem"],
        "end_reason": parsed["end_reason"], "refused": parsed["refused"],
        "blocks": parsed["blocks"], "records": len(recs),
        "session_label": header.get("session_label"), "device_model": header.get("device_model"),
    }
    if len(recs) < 2:
        report["note"] = "fewer than two records, nothing to measure"
        return report

    ts = [r[0] for r in recs]
    arrival = [r[1] for r in recs]
    dts = [b - a for a, b in zip(ts, ts[1:])]
    positive = [d for d in dts if d > 0]
    # the span runs from the first to the latest timestamp seen, so out of order events never
    # shorten it
    span_ns = max(ts) - ts[0]
    report["span_s"] = span_ns / 1e9
    report["duplicates"] = sum(1 for d in dts if d == 0)
    report["out_of_order"] = sum(1 for d in dts if d < 0)
    report["interval_ms"] = None if not positive else {k: (v / 1e6 if k != "n" else v)
                                                       for k, v in stats(positive).items()}
    report["mean_rate_hz"] = (len(positive) / (span_ns / 1e9)) if span_ns > 0 else None

    gaps = {}
    for limit in gap_limits_ms:
        over = [d for d in positive if d > limit * 1e6]
        lost_ns = sum(over)
        gaps[str(limit)] = {
            "count": len(over),
            "total_s": lost_ns / 1e9,
            # coverage is the share of the span not inside an interval longer than the limit.
            # it says nothing about whether the samples that did arrive were plausible
            "coverage": (1 - lost_ns / span_ns) if span_ns > 0 else None,
        }
    report["gaps"] = gaps
    report["longest_gap_s"] = max(positive) / 1e9 if positive else None

    # arrival minus sensor time is only a delivery delay if both use the elapsed realtime base.
    # android does not promise that, so a negative or huge value is reported as a base mismatch
    lat = [a - t for t, a in zip(ts, arrival)]
    lat_ms = [x / 1e6 for x in lat]
    report["arrival_minus_event_ms"] = stats(lat_ms)
    report["time_base_suspect"] = min(lat_ms) < 0 or max(lat_ms) > 10_000

    adts = [b - a for a, b in zip(arrival, arrival[1:])]
    # a batch is events whose sensor times are spread out but which arrived together
    batched = sum(1 for a, d in zip(adts, dts) if 0 <= a < batch_arrival_ms * 1e6 and d > 5e6)
    report["batched_deliveries"] = batched
    report["arrival_out_of_order"] = sum(1 for a in adts if a < 0)

    mags = [math.sqrt(x * x + y * y + z * z) / G0 for _, _, x, y, z in recs]
    report["magnitude_g"] = {"min": min(mags), "max": max(mags)}
    max_range = header.get("sensor_max_range_ms2")
    if isinstance(max_range, (int, float)) and max_range > 0:
        limit = 0.98 * max_range
        report["saturated_samples"] = sum(
            1 for _, _, x, y, z in recs if max(abs(x), abs(y), abs(z)) >= limit)
    else:
        report["saturated_samples"] = None
    return report


GOLDEN_HEADER = ('{"format":"soswitch-x1","format_version":1,"session_id":"golden",'
                 '"session_label":"x1-golden","sensor_max_range_ms2":78.4532}')


# synthetic events chosen to exercise every analysis path: a 300 ms interval at 50, a duplicate
# timestamp at 70, an out of order event at 80 and a batch of arrivals at 90 to 92
def golden_records():
    recs = []
    t = 1_000_000_000
    for i in range(100):
        if i == 50:
            t += 300_000_000
        elif i == 70:
            pass
        elif i == 80:
            t -= 10_000_000
        elif i > 0:
            t += 20_000_000
        arrival = t + 5_000_000 + (i % 4) * 1_000_000
        if 90 <= i <= 92:
            arrival = 2_900_000_000 + 600_000_000 + i
        x = (i % 7) * 0.25 - 0.75
        y = 9.80665 if i != 60 else 78.4532
        z = -(i % 3) * 0.5
        recs.append((t, arrival, x, y, z))
    return recs


def main(argv):
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("analyse")
    a.add_argument("file")
    a.add_argument("--json", action="store_true")
    a.add_argument("--gap-ms", type=float, nargs="+", default=[100, 250, 1000])
    g = sub.add_parser("make-golden")
    g.add_argument("out")
    args = ap.parse_args(argv)

    if args.cmd == "make-golden":
        with open(args.out, "wb") as fh:
            fh.write(encode(GOLDEN_HEADER, golden_records(), block_records=32))
        return 0

    with open(args.file, "rb") as fh:
        data = fh.read()
    report = analyse(read(data), tuple(args.gap_ms))
    report["sha256"] = hashlib.sha256(data).hexdigest()
    report["bytes"] = len(data)
    if args.json:
        print(json.dumps(report, indent=2, sort_keys=True))
    else:
        for k in sorted(report):
            print("%-24s %s" % (k, report[k]))
    return 0 if report["integrity"] == "complete" else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
