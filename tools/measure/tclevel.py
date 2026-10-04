"""Measure the actual condition of the control-vinyl signal on an input.

This is the measurement that discriminates the user's hypothesis. If the
timecode really is arriving weak, that shows here as a small peak/RMS
relative to full scale. If the level is healthy, then "the circle is 2-3
dots" is telling us about the scope's rendering, not about the signal.

Serato CV02 carries a ~1 kHz quadrature pair, so a healthy input shows a
strong 1 kHz component on BOTH channels, roughly equal in amplitude, about
90 degrees apart.
"""
import struct, sys, math

RATE = 44100


def load(path):
    raw = open(path, "rb").read()
    n = len(raw) // 4
    d = struct.unpack("<%df" % n, raw)
    return list(d[0::2]), list(d[1::2])


def goertzel(sig, f, rate):
    w = 2.0 * math.pi * f / rate
    c = 2.0 * math.cos(w)
    s1 = s2 = 0.0
    for x in sig:
        s0 = x + c * s1 - s2
        s2, s1 = s1, s0
    return math.sqrt(max(0.0, s1 * s1 + s2 * s2 - c * s1 * s2)) * 2.0 / len(sig)


def carrier(sig, rate):
    best, bp = 0.0, -1.0
    f = 300.0
    while f <= 3000.0:
        p = goertzel(sig, f, rate)
        if p > bp:
            bp, best = p, f
        f += 5.0
    lo, hi = best - 5.0, best + 5.0
    for _ in range(30):
        m1 = lo + (hi - lo) / 3.0
        m2 = hi - (hi - lo) / 3.0
        if goertzel(sig, m1, rate) < goertzel(sig, m2, rate):
            lo = m1
        else:
            hi = m2
    return (lo + hi) / 2.0, bp


def stats(name, sig):
    pk = max(map(abs, sig))
    rms = math.sqrt(sum(x * x for x in sig) / len(sig))
    dc = sum(sig) / len(sig)
    return pk, rms, dc


def analyse(path, rate=RATE):
    L, R = load(path)
    seg = slice(rate // 2, rate // 2 + rate)  # 1 s from the middle
    Ls, Rs = L[seg], R[seg]
    print(f"{path}  ({len(L)} frames, {len(L)/rate:.2f}s @ {rate} Hz)")
    for nm, s in (("L", Ls), ("R", Rs)):
        pk, rms, dc = stats(nm, s)
        db = 20 * math.log10(pk) if pk > 0 else -999
        print(f"  {nm}: peak {pk:.4f} ({db:6.1f} dBFS)  rms {rms:.4f}  dc {dc:+.5f}")
    f0, amp = carrier(Ls, rate)
    fr, ampr = carrier(Rs, rate)
    print(f"  carrier L {f0:7.1f} Hz amp {amp:.4f} | R {fr:7.1f} Hz amp {ampr:.4f}")
    if f0 > 0:
        print(f"  samples per revolution: {rate/f0:.1f}")
    if amp > 0 and ampr > 0:
        print(f"  channel balance: {20*math.log10(ampr/amp):+.2f} dB")
    # Quadrature phase between the two channels at the carrier.
    n = len(Ls)
    w = 2 * math.pi * f0 / rate
    def iq(s):
        i = sum(s[k] * math.cos(w * k) for k in range(n))
        q = sum(s[k] * math.sin(w * k) for k in range(n))
        return math.atan2(q, i)
    d = math.degrees(iq(Rs) - iq(Ls)) % 360.0
    if d > 180:
        d -= 360
    print(f"  L/R phase: {d:+.1f} deg (ideal +/-90)")
    pkmax = max(max(map(abs, Ls)), max(map(abs, Rs)))
    head = -20 * math.log10(pkmax) if pkmax > 0 else 999
    print(f"  -> {head:.1f} dB of unused headroom before full scale")


if __name__ == "__main__":
    rate = int(sys.argv[1]) if sys.argv[1].isdigit() else RATE
    files = sys.argv[2:] if sys.argv[1].isdigit() else sys.argv[1:]
    for p in files:
        analyse(p, rate)
        print()
