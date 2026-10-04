"""Count dropped/repeated samples from an ANALOG loopback of a sine.

A ramp cannot be used here: audio interfaces are AC-coupled, so a slow
ramp is DC and gets blocked. A sine is in-band and survives, and it still
carries the information - if samples are lost or re-sent, the phase of the
recovered sine steps by (lost samples * omega). Measuring those steps
turns "it sounds crackly" into "N samples went missing, M times a second".

Gain, DC offset and noise in the analog path do not affect phase.
"""
import struct, sys, math

RATE = 44100


def load(path):
    raw = open(path, "rb").read()
    n = len(raw) // 4
    d = struct.unpack("<%df" % n, raw)
    L, R = d[0::2], d[1::2]
    return (L if max(map(abs, L)) > max(map(abs, R)) else R)


def estimate_freq(sig):
    """Zero-crossing estimate, median over the capture (robust to glitches)."""
    xs = []
    for i in range(1, len(sig)):
        if sig[i - 1] < 0 <= sig[i]:
            xs.append(i - 1 + (0 - sig[i - 1]) / (sig[i] - sig[i - 1]))
    per = sorted(xs[i + 1] - xs[i] for i in range(len(xs) - 1))
    return RATE / per[len(per) // 2]


def analyse(path):
    sig = load(path)
    F = len(sig)
    f0 = estimate_freq(sig)
    w = 2 * math.pi * f0 / RATE
    print(f"{path}: {F} frames ({F/RATE:.2f}s), carrier {f0:.2f} Hz")

    # Quadrature demodulate, then box-filter to kill the 2*f0 image.
    N = max(8, int(round(RATE / f0)))          # one carrier period
    I = [0.0] * F
    Q = [0.0] * F
    for n in range(F):
        I[n] = sig[n] * math.cos(w * n)
        Q[n] = sig[n] * math.sin(w * n)

    def smooth(a):
        out = [0.0] * F
        acc = sum(a[:N])
        out[N // 2] = acc / N
        for n in range(N, F):
            acc += a[n] - a[n - N]
            out[n - N // 2] = acc / N
        return out

    I, Q = smooth(I), smooth(Q)

    lo, hi = N, F - N
    ph = [math.atan2(Q[n], I[n]) for n in range(F)]
    amp = [math.hypot(I[n], Q[n]) for n in range(F)]
    med_amp = sorted(amp[lo:hi])[(hi - lo) // 2]

    # Unwrapped phase step per sample; a clean carrier gives ~0.
    jumps = []
    prev = ph[lo]
    for n in range(lo + 1, hi):
        d = ph[n] - prev
        while d > math.pi:
            d -= 2 * math.pi
        while d < -math.pi:
            d += 2 * math.pi
        prev = ph[n]
        # convert a phase step into "samples of carrier skipped"
        lost = d / w
        if abs(lost) > 0.5 and amp[n] > 0.3 * med_amp:
            jumps.append((n, lost))

    # Group adjacent samples into single events.
    ev = []
    for n, lost in jumps:
        if ev and n - ev[-1][-1][0] <= N:
            ev[-1].append((n, lost))
        else:
            ev.append([(n, lost)])

    dur = (hi - lo) / RATE
    print(f"  phase-discontinuity events : {len(ev)}  ({len(ev)/dur:.1f}/s)")
    if ev:
        net = [sum(l for _, l in e) for e in ev]
        lost = [x for x in net if x < 0]
        gained = [x for x in net if x > 0]
        print(f"  events losing samples      : {len(lost)}  "
              f"median {sorted(lost)[len(lost)//2]:.1f} samples" if lost else
              "  events losing samples      : 0")
        print(f"  events repeating samples   : {len(gained)}  "
              f"median {sorted(gained)[len(gained)//2]:.1f} samples" if gained else
              "  events repeating samples   : 0")
        tot = sum(abs(x) for x in net)
        print(f"  total samples disturbed    : {tot:.0f} of {hi-lo} "
              f"({100*tot/(hi-lo):.2f}%)")
    # Amplitude collapse indicates the carrier itself is destroyed, not
    # merely time-shifted.
    low = sum(1 for n in range(lo, hi) if amp[n] < 0.3 * med_amp)
    print(f"  carrier-amplitude collapses: {100*low/(hi-lo):.2f}% of samples")


if __name__ == "__main__":
    for p in sys.argv[1:]:
        analyse(p)
        print()
