# Experiment X1 preparation: raw accelerometer recording

Prepared on 25 December 2026. X1 is Claude Chat's proposal to measure the real timestamp and
sampling behaviour of the phone's accelerometer. This file covers the engineering side only;
nothing has been recorded yet. The recorder was built on 25 December 2026 and is described
in the last section.

## What would be recorded

Per sample: the sensor event timestamp (`SensorEvent.timestamp`, nanoseconds), the arrival
time of the callback on the monotonic clock (`SystemClock.elapsedRealtimeNanos()`), and x, y
and z in m/s². Per session, in a header: device model, Android version, sensor name, vendor,
maximum range, resolution, minimum and maximum delay, the requested mode and period, app
version, session label and a free text conditions field. Duplicate and out-of-order events
are kept as they arrive, never dropped, so that they can be counted afterwards. Gaps are
computed in analysis, not in the phone.

Arrival time is when the callback ran, not when the hardware sampled; the two differ by the
platform's delivery delay and by any batching, which is part of what X1 is meant to show.

## Storage

| Rate | Samples per day | Binary, 28 bytes each | Text, about 70 bytes each |
|---|---|---|---|
| 50 Hz | 4.32 million | 121 MB | 302 MB |
| 67 Hz, the rate measured in 011 and 013 | 5.79 million | 162 MB | 405 MB |
| 100 Hz, the highest seen | 8.64 million | 242 MB | 605 MB |

The proposal is a binary file of fixed 28 byte records (two 64 bit integers and three 32 bit
floats), written in blocks with a SHA-256 per block, so that a truncated or damaged file can
be detected. Float32 keeps about seven significant digits, far finer than any phone
accelerometer's resolution. A 10 minute pilot at 100 Hz is about 1.7 MB.

## Privacy and handling

Raw motion data can reveal when a person sleeps, walks and leaves home, so it is personal data
even without audio. The recorder would be off by default, started only by the developer
extras, never by the protected person's interface, stored in `no_backup` (excluded from cloud
backup and device transfer by decision 0005), and pulled over USB to
`~/Desktop/SOSwitch-Evidence/`, never into Git or any online service.

## Steps

1. Build the recorder behind an explicit extra, off by default, with a size cap that stops
   recording before the phone runs short of space.
2. A 10 minute pilot on the Realme to check file integrity, overhead and that the analysis
   reads the file back exactly.
3. Agree the 24 hour protocol, including storage, battery conditions and who carries the
   phone, before running it. Not before the L1 lease run, and never while another session is
   active, because installing a new APK ends any running session.

## As built, 25 December 2026

The recorder is in `app/src/main/java/com/soswitch/app/instrumentation/x1/` and the offline
reader and analyser in `tools/analyse_x1.py`. The format is the one proposed above, with the
blocks chained by SHA-256 from the file header to a footer that records why recording ended
and how many events were refused after the size cap. A file without its footer is reported
as truncated, and one with a changed, missing or reordered block as corrupt, keeping only
the blocks that verified.

The Python reader was written from the format description rather than from the Kotlin, and
both writers produce the committed synthetic file `app/src/test/resources/x1/golden.bin`
byte for byte, which `X1EncoderTest` and `tools/test_analyse_x1.py` both check. The
analyser reports the sample interval distribution, duplicates, out of order events, gaps
over 100, 250 and 1000 ms with the share of the span they leave uncovered, the arrival
delay, batched deliveries, the magnitude range and samples at 98% of the sensor's maximum
range. It flags the arrival delay as suspect when it is negative or over 10 s, because
Android does not promise that sensor timestamps share the elapsed realtime base.

It is started only by the developer extras and never by default:

```bash
adb shell am start -n com.soswitch.app/.MainActivity --es session_label x1-pilot \
    --ez wake_lock_enabled true --ez x1_record true --es x1_conditions "phone face up on table"
python3 -I tools/analyse_x1.py analyse x1-<session>.bin
```

The cap is the smaller of 400 MB and half the free space at the start. Encoding runs on the
main looper with the sensor callback, and writing on the logger's single thread. A killed
process loses at most the block being filled, about 15 s at 67 Hz, plus anything still queued
for the writer. The overhead on the phone has not been measured; the pilot is where that
happens, and nothing has run on the Realme yet.
