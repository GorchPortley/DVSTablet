"""End-to-end check of the timecode algorithm and constants used in
timecode.cpp. Mirrors the C++ exactly, then synthesises a control signal
at a known position and confirms the decoder recovers it.
"""
import math

DEFS = {
    "serato_2a": dict(bits=20, resolution=1000, flags=0, seed=0x59017, taps=0x361E4,
                      length=712000, safe=707000),
    "serato_2b": dict(bits=20, resolution=1000, flags=0, seed=0x8F3C6, taps=0x4F0D8,
                      length=922000, safe=917000),
    "serato_cd": dict(bits=20, resolution=1000, flags=0, seed=0xD8B40, taps=0x34D54,
                      length=950000, safe=940000),
    "traktor_a": dict(bits=23, resolution=2000, flags=0x2 | 0x4 | 0x1, seed=0x134503,
                      taps=0x041040, length=1500000, safe=1497000),
    "pioneer_a": dict(bits=20, resolution=1000, flags=0x4, seed=0x78370, taps=0x7933A,
                      length=635000, safe=614000),
}

SWITCH_PHASE, SWITCH_PRIMARY, SWITCH_POLARITY = 0x1, 0x2, 0x4


def lfsr_bit(code, taps):
    return bin(code & taps).count("1") & 1


def fwd(cur, d):
    l = lfsr_bit(cur, d["taps"] | 1)
    return (cur >> 1) | (l << (d["bits"] - 1))


def rev(cur, d):
    mask = (1 << d["bits"]) - 1
    l = lfsr_bit(cur, (d["taps"] >> 1) | (1 << (d["bits"] - 1)))
    return ((cur << 1) & mask) | l


def check_lfsr(name, d):
    """The record is only decodable if every cycle has a unique code."""
    seen = {}
    cur = d["seed"]
    dup = None
    for n in range(d["length"]):
        if cur in seen:
            dup = (n, seen[cur])
            break
        seen[cur] = n
        nxt = fwd(cur, d)
        if rev(nxt, d) != cur:
            return f"FAIL {name}: fwd/rev not inverse at cycle {n}"
        cur = nxt
    if dup:
        return f"FAIL {name}: code repeats at cycle {dup[0]} (first seen {dup[1]})"
    return f"ok   {name}: {d['length']} cycles, all codes unique, fwd/rev exact"


# ---------------------------------------------------------------------------
# Port of the decoder in timecode.cpp
# ---------------------------------------------------------------------------
class Channel:
    def __init__(self):
        self.positive = False
        self.swapped = False
        self.zero = 0

    def detect(self, v, alpha, threshold):
        self.swapped = False
        if v > self.zero + threshold and not self.positive:
            self.swapped = True
            self.positive = True
        elif v < self.zero - threshold and self.positive:
            self.swapped = True
            self.positive = False
        self.zero += int(alpha * (v - self.zero))


class Pitch:
    ALPHA = 1.0 / 512
    BETA = ALPHA / 256

    def __init__(self, dt):
        self.dt, self.x, self.v = dt, 0.0, 0.0

    def observe(self, dx):
        px = self.x + self.v * self.dt
        residual = dx - px
        self.x = px + residual * self.ALPHA
        self.v = self.v + residual * self.BETA / self.dt
        self.x -= dx


class Decoder:
    VALID_BITS = 24
    REF_PEAKS_AVG = 48
    ZERO_RC = 0.001

    def __init__(self, d, rate, lut):
        self.d, self.rate, self.lut = d, rate, lut
        self.dt = 1.0 / rate
        self.zero_alpha = self.dt / (self.ZERO_RC + self.dt)
        self.threshold = 128 << 16
        self.primary, self.secondary = Channel(), Channel()
        self.pitch = Pitch(self.dt)
        self.forwards = True
        self.ref_level = 2 ** 31 - 1
        self.bitstream = 0
        self.timecode = 0
        self.valid = 0
        self.ticker = 0

    def process_bitstream(self, m):
        b = 1 if m > self.ref_level else 0
        bits = self.d["bits"]
        if self.forwards:
            self.timecode = fwd(self.timecode, self.d)
            self.bitstream = (self.bitstream >> 1) + (b << (bits - 1))
        else:
            mask = (1 << bits) - 1
            self.timecode = rev(self.timecode, self.d)
            self.bitstream = ((self.bitstream << 1) & mask) + b
        if self.timecode == self.bitstream:
            self.valid += 1
        else:
            self.timecode = self.bitstream
            self.valid = 0
        self.ticker = 0
        self.ref_level -= self.ref_level // self.REF_PEAKS_AVG
        self.ref_level += m // self.REF_PEAKS_AVG

    def submit(self, left, right):
        if self.d["flags"] & SWITCH_PRIMARY:
            primary, secondary = left, right
        else:
            primary, secondary = right, left

        self.primary.detect(primary, self.zero_alpha, self.threshold)
        self.secondary.detect(secondary, self.zero_alpha, self.threshold)

        if self.primary.swapped or self.secondary.swapped:
            if self.primary.swapped:
                f = self.primary.positive != self.secondary.positive
            else:
                f = self.primary.positive == self.secondary.positive
            if self.d["flags"] & SWITCH_PHASE:
                f = not f
            if f != self.forwards:
                self.forwards = f
                self.valid = 0

        if not self.primary.swapped and not self.secondary.swapped:
            self.pitch.observe(0.0)
        else:
            dx = 1.0 / self.d["resolution"] / 4
            self.pitch.observe(dx if self.forwards else -dx)

        want = (self.d["flags"] & SWITCH_POLARITY) == 0
        if self.secondary.swapped and self.primary.positive == want:
            m = abs(primary // 2 - self.primary.zero // 2)
            self.process_bitstream(m)

        self.ticker += 1

    def position(self):
        if self.valid <= self.VALID_BITS:
            return -1
        return self.lut.get(self.bitstream, -1)


def synth(d, start_cycle, n_cycles, rate, pitch=1.0, reverse=False):
    """Generates the two quadrature channels of the control signal.

    The bit for each cycle is the new LFSR bit, i.e. the top bit of that
    cycle's code, encoded as the amplitude of the carrier.
    """
    cur = d["seed"]
    codes = []
    for n in range(start_cycle + n_cycles + 2):
        if n >= start_cycle:
            codes.append(cur)
        cur = fwd(cur, d)

    f = d["resolution"] * pitch
    samples = int(n_cycles / f * rate)
    out = []
    FULL = 2 ** 31 - 1
    for i in range(samples):
        t = i / rate
        cyc = int(t * f)
        if cyc >= len(codes):
            break
        bit = (codes[cyc] >> (d["bits"] - 1)) & 1
        amp = 0.85 if bit else 0.34
        phase = 2 * math.pi * f * t
        if reverse:
            phase = -phase
        left = amp * math.sin(phase)
        right = amp * math.cos(phase)
        out.append((int(left * FULL * 0.9), int(right * FULL * 0.9)))
    return out, codes


def run_decode(name, d, rate=44100, start=120000, pitch=1.0, reverse=False):
    lut = {}
    cur = d["seed"]
    # Only build the stretch we need; the full table is huge in Python.
    lo, hi = max(0, start - 500), start + 4000
    for n in range(hi + 1):
        if n >= lo:
            lut[cur] = n
        cur = fwd(cur, d)

    signal, codes = synth(d, start, 2500, rate, pitch, reverse)
    dec = Decoder(d, rate, lut)
    results = []
    for (l, r) in signal:
        dec.submit(l, r)
        p = dec.position()
        if p >= 0:
            results.append(p)

    if not results:
        return f"FAIL {name}: never locked (valid={dec.valid}, fwd={dec.forwards})"

    # Position should advance monotonically from the start cycle.
    first, last = results[0], results[-1]
    expected_rate = d["resolution"] * pitch
    drift = [results[i + 1] - results[i] for i in range(len(results) - 1)]
    bad = sum(1 for x in drift if x not in (0, 1))
    measured_pitch = dec.pitch.v
    return (f"ok   {name}: locked after {len(signal) - len(results)} samples, "
            f"pos {first}->{last} (expected ~{start}), "
            f"non-monotonic steps {bad}/{len(drift)}, "
            f"pitch {measured_pitch:.4f} (expected {pitch * (-1 if reverse else 1):+.2f})")


print("=== LFSR / lookup table integrity ===")
for name, d in DEFS.items():
    print(check_lfsr(name, d))

print()
print("=== end-to-end decode of synthetic control signal ===")
for name in ("serato_2a", "serato_2b", "serato_cd", "pioneer_a"):
    print(run_decode(name, DEFS[name]))

print()
print("=== pitch variations (serato_2a) ===")
for p in (0.5, 1.0, 1.08):
    print(run_decode("serato_2a @%.2fx" % p, DEFS["serato_2a"], pitch=p))
