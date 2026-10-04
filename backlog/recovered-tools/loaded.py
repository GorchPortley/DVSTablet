"""Compare sample rates with the engine under real load.

The idle comparison is not the condition that matters: the crackle has
always scaled with engine load. Both decks play in INT mode throughout, so
the engine is rendering two tracks while the diagnostic tone (applied
after the decks, so the load is preserved) provides the measured signal.
"""
import subprocess, io, contextlib, time
import drive as d
import phase

S = ("C:/Users/Adrian/AppData/Local/Temp/claude/"
     "C--Users-Adrian-Documents-Projects-DVSTablet/"
     "e65e24f8-8262-407d-a6c1-f99b0d27285f/scratchpad/")

RATES = [("96k", 96000), ("44.1k", 44100), ("96k", 96000)]  # repeat 96k last
REPS = 3


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def recue_both():
    """Keep both decks playing; tracks are ~5 min and will otherwise end."""
    n = d.dump()
    for t, x, y, top in n:
        if t == "RECUE":
            d.tap(x, y)
            time.sleep(0.4)


def open_setup():
    n = d.dump()
    s = d.find(n, "SETUP")
    if s:
        d.tap(s[0], s[1])
        time.sleep(2)


def close_setup():
    n = d.dump()
    c = d.find(n, "CLOSE")
    if c:
        d.tap(c[0], c[1])
        time.sleep(2)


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
    results = {}
    for label, hz in RATES:
        close_setup()
        recue_both()
        open_setup()
        if not d.chip("Sample rate", label):
            print(f"{label}: could not select")
            continue
        settle(20)
        st = d.stats()
        if st:
            print(f"[{label} loaded] " + st.split("TurnTablet: ")[-1], flush=True)
        vals = []
        for r in range(REPS):
            if not d.capture():
                print(f"  {label} rep {r}: capture failed", flush=True)
                continue
            f = S + f"load{hz}_r{r}.raw"
            d.pull(f)
            ev, pct = events(f, hz)
            if ev is not None:
                vals.append((ev, pct))
            print(f"  {label} rep {r}: {ev}/s  {pct}% disturbed", flush=True)
        results.setdefault(label, []).extend(vals)
    print()
    print("=== under load: two decks rendering ===")
    for label, vals in results.items():
        e = [v[0] for v in vals]
        p = [v[1] for v in vals]
        if not e:
            continue
        print(f"  {label:>6}: mean {sum(e)/len(e):5.2f}/s  (min {min(e):4.1f} max {max(e):4.1f})"
              f"   disturbed mean {sum(p)/len(p):.3f}%   n={len(e)}")
