"""Independent reference for the YAMNet log mel front end.

    python3 -I eval/audio/yamnet_frontend_reference.py <output folder>

Written from features.py and params.py of tensorflow/models research/audioset/yamnet and from
linear_to_mel_weight_matrix in tensorflow's mel_ops.py, read on 25 December 2026, not from
the Kotlin. It uses a direct DFT rather than an FFT, so the Kotlin FFT is checked against a
different algorithm. Only the standard library is used.

It writes golden-waveform.csv (one float32 sample per line) and golden-logmel.csv (one frame
per line, 64 values) from a synthetic signal: a 1 kHz tone, a 3150 Hz tone and seeded
pseudo random noise. Nothing here is recorded audio.
"""
import math
import os
import struct
import sys

SR = 16000.0
WIN = 400
HOP = 160
NFFT = 512
BINS = NFFT // 2 + 1
BANDS = 64
LO, HI = 125.0, 7500.0
OFFSET = 0.001
SEED = 20261225


def f32(x):
    return struct.unpack("<f", struct.pack("<f", x))[0]


def waveform(n=1200):
    state = SEED
    out = []
    for i in range(n):
        state = (6364136223846793005 * state + 1442695040888963407) % (1 << 64)
        noise = ((state >> 11) / float(1 << 53)) * 2 - 1
        t = i / SR
        out.append(f32(0.4 * math.sin(2 * math.pi * 1000 * t) + 0.2 * math.sin(2 * math.pi * 3150 * t)
                       + 0.05 * noise))
    return out


def hz_to_mel(f):
    return 1127.0 * math.log(1.0 + f / 700.0)


def mel_matrix():
    lo, hi = hz_to_mel(LO), hz_to_mel(HI)
    edges = [lo + i * (hi - lo) / (BANDS + 1) for i in range(BANDS + 2)]
    nyq = SR / 2
    m = [[0.0] * BANDS]
    for k in range(1, BINS):
        mel = hz_to_mel(k * nyq / (BINS - 1))
        row = []
        for b in range(BANDS):
            lower = (mel - edges[b]) / (edges[b + 1] - edges[b])
            upper = (edges[b + 2] - mel) / (edges[b + 2] - edges[b + 1])
            row.append(max(0.0, min(lower, upper)))
        m.append(row)
    return m


def log_mel(x):
    hann = [0.5 - 0.5 * math.cos(2 * math.pi * n / WIN) for n in range(WIN)]
    m = mel_matrix()
    frames = 1 + (len(x) - WIN) // HOP
    out = []
    for f in range(frames):
        seg = [x[f * HOP + n] * hann[n] for n in range(WIN)]
        mag = []
        for k in range(BINS):
            re = sum(seg[n] * math.cos(2 * math.pi * k * n / NFFT) for n in range(WIN))
            im = -sum(seg[n] * math.sin(2 * math.pi * k * n / NFFT) for n in range(WIN))
            mag.append(math.sqrt(re * re + im * im))
        out.append([math.log(sum(mag[k] * m[k][b] for k in range(BINS)) + OFFSET) for b in range(BANDS)])
    return out


def main(argv):
    folder = argv[0]
    x = waveform()
    with open(os.path.join(folder, "golden-waveform.csv"), "w") as fh:
        fh.write("\n".join(repr(v) for v in x) + "\n")
    with open(os.path.join(folder, "golden-logmel.csv"), "w") as fh:
        for row in log_mel(x):
            fh.write(",".join(repr(v) for v in row) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
