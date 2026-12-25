# Experiment X1 preparation: raw accelerometer recording

Prepared on 25 December 2026. X1 is Claude Chat's proposal to measure the real timestamp and
sampling behaviour of the phone's accelerometer. This file covers the engineering side only;
nothing has been recorded and the recorder is not yet built.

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
