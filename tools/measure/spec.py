"""Spectral peak of a capture, by Goertzel scan - no numpy needed.

The zero-crossing estimate in phase.py is skewed by the very glitches we
are measuring, so it cannot be trusted to answer "is the device running at
the rate we think it is". This measures the carrier directly.

A 440 Hz tone generated at an assumed 44100 Hz and played back by a device
actually clocked at R will come back reading 440 * R / 44100, so the peak
frequency is a direct read-out of any rate error.
"""
import struct, sys, math

RATE = 44100


def load(path):
    raw = open(path, "rb").read()
    n = len(raw) // 4
    d = struct.unpack("<%df" % n, raw)
    L, R = d[0::2], d[1::2]
    return list(L if max(map(abs, L)) > max(map(abs, R)) else R)


def goertzel(sig, f):
    """Power at frequency f."""
    n = len(sig)
    w = 2.0 * math.pi * f / RATE
    c = 2.0 * math.cos(w)
    s1 = s2 = 0.0
    for x in sig:
        s0 = x + c * s1 - s2
        s2, s1 = s1, s0
    return s1 * s1 + s2 * s2 - c * s1 * s2


def analyse(path):
    sig = load(path)
    # Use a whole number of seconds from a quiet middle section.
    seg = sig[RATE : RATE * 3]
    best, bestp = 0.0, -1.0
    # Coarse scan 300-700 Hz, then refine.
    f = 300.0
    while f <= 700.0:
        p = goertzel(seg, f)
        if p > bestp:
            bestp, best = p, f
        f += 1.0
    lo, hi = best - 1.0, best + 1.0
    for _ in range(40):
        m1 = lo + (hi - lo) / 3.0
        m2 = hi - (hi - lo) / 3.0
        if goertzel(seg, m1) < goertzel(seg, m2):
            lo = m1
        else:
            hi = m2
    f0 = (lo + hi) / 2.0
    err = 100.0 * (f0 / 440.0 - 1.0)
    implied = RATE * f0 / 440.0
    print(f"{path}")
    print(f"  carrier            : {f0:.2f} Hz  ({err:+.2f}% vs 440)")
    print(f"  implied device rate: {implied:.0f} Hz  (we assume {RATE})")


if __name__ == "__main__":
    for p in sys.argv[1:]:
        analyse(p)
