"""Sample rate under load, on the build that pre-faults the track pages.

The earlier 96k-under-load figure (12.9/s) was taken before that fix, and
96k is precisely where it should matter most - the engine has half the
wall-clock time per frame there, so a page fault costs proportionally more.
Retesting is the only way to know whether 96k is genuinely bad under load
or was just suffering from the fault stalls.

Both decks are recued and set playing before each rate so the engine is
actually working, and the diagnostic tone (written after the decks, so the
load is preserved) is the measured signal.
"""
import subprocess, io, contextlib, time
import drive as d
import phase

RATES = [("44.1k", 44100), ("96k", 96000), ("44.1k", 44100)]
REPS = 3


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def on_mix():
    for _ in range(6):
        n = d.dump()
        if d.find(n, "CUES"):
            return True
        c = d.find(n, "CLOSE")
        if c:
            d.tap(c[0], c[1])
        time.sleep(2)
    return False


def on_setup():
    for _ in range(6):
        n = d.dump()
        if d.find(n, "Audio setup"):
            return True
        s = d.find(n, "SETUP")
        if s:
            d.tap(s[0], s[1])
        time.sleep(2)
    return False


def restart_decks():
    """Recue and put both decks in INT so they render regardless of the
    platter, then confirm the positions actually advance."""
    on_mix()
    n = d.dump()
    for t, x, y, top in n:
        if t == "RECUE":
            d.tap(x, y)
            time.sleep(0.5)
    n = d.dump()
    for t, x, y, top in n:
        if t == "INT":
            d.tap(x, y)
            time.sleep(0.5)
    time.sleep(3)
    a = [t for t, x, y, top in d.dump() if ":" in t and len(t) <= 5]
    time.sleep(3)
    b = [t for t, x, y, top in d.dump() if ":" in t and len(t) <= 5]
    print(f"    deck clocks {a} -> {b} ({'playing' if a != b else 'STALLED'})")
    return a != b


def events(path, rate):
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        phase.analyse(path, rate=rate)
    ev, pct = None, 0.0
    for line in buf.getvalue().splitlines():
        if "phase-discontinuity events" in line:
            ev = float(line.split("(")[1].split("/s")[0])
        if "total samples disturbed" in line:
            pct = float(line.split("(")[1].split("%")[0])
    return ev, pct


if __name__ == "__main__":
    out = {}
    for label, hz in RATES:
        restart_decks()
        if not on_setup():
            print(f"{label}: setup would not open")
            continue
        if not d.chip("Sample rate", label):
            print(f"{label}: could not select")
            continue
        settle(20)
        st = d.stats()
        if st:
            print(f"[{label}] " + st.split("TurnTablet: ")[-1], flush=True)
        vals = []
        for r in range(REPS):
            if not d.capture():
                print(f"  {label} rep {r}: capture failed", flush=True)
                continue
            f = f"rl_{hz}_r{r}.raw"
            d.pull(f)
            ev, pct = events(f, hz)
            if ev is not None:
                vals.append((ev, pct))
            print(f"  {label} rep {r}: {ev}/s  {pct}%", flush=True)
        out.setdefault(label, []).extend(vals)
    print()
    print("=== sample rate under load, with page pre-faulting ===")
    for label, vals in out.items():
        if not vals:
            continue
        e = [v[0] for v in vals]
        p = [v[1] for v in vals]
        print(f"  {label:>6}: mean {sum(e)/len(e):5.2f}/s (min {min(e):4.1f} max {max(e):4.1f})"
              f"  disturbed {sum(p)/len(p):.3f}%  n={len(e)}")
