"""Decode a loopback capture of the ramp test signal.

Each transmitted sample carries its own sequence number, so the returned
stream can be diffed against a perfect counter. That names the fault
instead of just measuring how bad it sounds:

  dropped   - index jumps forward   (samples lost on the wire)
  repeated  - index stands still    (buffer re-sent)
  backwards - index jumps back      (reordering / stale buffer reuse)
  garbage   - value is not a valid index at all (byte misalignment)
"""
import struct, sys, math
from collections import Counter

RATE = 44100
SCALE = 8388608.0          # value = index / SCALE, index is 23 bits
WRAP = 0x800000


def load(path):
    raw = open(path, "rb").read()
    n = len(raw) // 4
    d = struct.unpack("<%df" % n, raw)
    return d[0::2], d[1::2]


def analyse(path):
    L, R = load(path)
    F = len(L)
    # The ramp is positive on the left, negated on the right.
    lpk, rpk = max(map(abs, L)), max(map(abs, R))
    sig, ch = (L, "in5") if lpk > rpk else (R, "in6")
    inverted = (sig is R)
    print(f"{F} frames ({F/RATE:.2f}s), ramp on {ch}, peak {max(lpk,rpk):.4f}")

    idx = [int(round((-v if inverted else v) * SCALE)) for v in sig]

    dropped = repeated = backwards = garbage = good = 0
    jumps = Counter()
    for i in range(1, F):
        a, b = idx[i - 1], idx[i]
        if not (0 <= b < WRAP):
            garbage += 1
            continue
        d = (b - a) % WRAP
        if d == 1:
            good += 1
        elif d == 0:
            repeated += 1
        elif d < WRAP // 2:
            dropped += 1
            jumps[d] += 1
        else:
            backwards += 1
            jumps[-(WRAP - d)] += 1

    tot = F - 1
    print(f"  in sequence : {good:7d}  ({100*good/tot:6.2f}%)")
    print(f"  dropped     : {dropped:7d}  ({100*dropped/tot:6.2f}%)")
    print(f"  repeated    : {repeated:7d}  ({100*repeated/tot:6.2f}%)")
    print(f"  backwards   : {backwards:7d}  ({100*backwards/tot:6.2f}%)")
    print(f"  garbage     : {garbage:7d}  ({100*garbage/tot:6.2f}%)")
    if jumps:
        print("  most common jump sizes (samples):", jumps.most_common(8))

    # A byte-misalignment shows up as values that are the true index with
    # bits shifted; check for that explicitly.
    if garbage > tot * 0.02:
        print("  -> high garbage: values are not valid indices, which means")
        print("     the byte stream itself is misaligned, not just late.")
    elif dropped + repeated > tot * 0.02:
        print("  -> samples are being lost/re-sent: a timing/buffer fault,")
        print("     the bytes themselves are intact.")
    elif backwards > tot * 0.02:
        print("  -> stream goes backwards: a buffer is being reused while")
        print("     still in flight, or URBs complete out of order.")
    else:
        print("  -> stream is clean.")


def selftest():
    """Validate the detector against known, deliberately injected faults."""
    print("=== self-test on synthetic data ===")
    n = 40000
    perfect = [(i % WRAP) / SCALE for i in range(n)]

    def write(name, vals):
        with open(name, "wb") as f:
            for v in vals:
                f.write(struct.pack("<ff", v, -v))

    write("_st_clean.raw", perfect)
    bad = list(perfect)
    for k in range(500, n, 997):            # drop 40 samples every ~997
        for j in range(k, min(k + 40, n)):
            bad[j] = perfect[min(j + 40, n - 1)]
    write("_st_drop.raw", bad)
    rep = list(perfect)
    for k in range(500, n, 997):
        for j in range(k, min(k + 20, n)):
            rep[j] = perfect[k]
    write("_st_rep.raw", rep)

    for f, label in [("_st_clean.raw", "clean"), ("_st_drop.raw", "injected drops"),
                     ("_st_rep.raw", "injected repeats")]:
        print(f"\n-- {label} --")
        analyse(f)


if __name__ == "__main__":
    if len(sys.argv) > 1:
        analyse(sys.argv[1])
    else:
        selftest()
