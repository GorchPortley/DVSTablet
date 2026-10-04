"""Queue depth, retested under the current architecture.

Depth was tested once before and made no difference - but that was the old
scheme, which primed the queue once and then submitted one URB per input
completion, so the depth collapsed within milliseconds no matter what it
was set to. Now the depth is actively maintained, so the knob should
finally do something. Residual starvation currently runs at ~3.5/s against
a glitch rate of 3.6/s, which is why this is the thing to try.
"""
import subprocess, io, contextlib, re
import drive as d
import phase

DEPTHS = ["4", "8", "12"]
REPS = 3


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def events(path):
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        phase.analyse(path, rate=44100)
    ev, pct = None, 0.0
    for line in buf.getvalue().splitlines():
        if "phase-discontinuity events" in line:
            ev = float(line.split("(")[1].split("/s")[0])
        if "total samples disturbed" in line:
            pct = float(line.split("(")[1].split("%")[0])
    return ev, pct


def starved_rate():
    """starvations per second, from two stat lines five seconds apart."""
    a = d.stats()
    settle(10)
    b = d.stats()
    def get(line, key):
        m = re.search(key + r" (\d+)", line)
        return int(m.group(1)) if m else None
    sa, sb = get(a, "starved"), get(b, "starved")
    return (sb - sa) / 10.0 if (sa is not None and sb is not None) else None


if __name__ == "__main__":
    out = {}
    for depth in DEPTHS:
        if not d.chip("Output queue depth", depth):
            print(f"depth {depth}: could not select")
            continue
        settle(20)
        sr = starved_rate()
        vals = []
        for r in range(REPS):
            if not d.capture():
                print(f"  depth {depth} rep {r}: capture failed", flush=True)
                continue
            f = f"depth{depth}_r{r}.raw"
            d.pull(f)
            ev, pct = events(f)
            if ev is not None:
                vals.append((ev, pct))
            print(f"  depth {depth} rep {r}: {ev}/s  {pct}%", flush=True)
        if vals:
            out[depth] = (vals, sr)
        print(f"depth {depth}: starvation {sr}/s", flush=True)
    print()
    print("=== queue depth, two decks playing ===")
    for depth, (vals, sr) in out.items():
        e = [v[0] for v in vals]
        p = [v[1] for v in vals]
        print(f"  depth {depth:>2}: glitches mean {sum(e)/len(e):5.2f}/s "
              f"(min {min(e):4.1f} max {max(e):4.1f})  disturbed {sum(p)/len(p):.3f}%  "
              f"starvation {sr}/s")
