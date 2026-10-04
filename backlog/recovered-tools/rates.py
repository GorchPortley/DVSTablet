"""Does the sample rate matter?

The OUT endpoint is serviced once per microframe, 8000/s. At 44100 that is
5.5125 frames per packet - fractional, so the packet cadence can never be
exactly regular and the credit has to be smoothed. At 48000 it is exactly
6, and at 96000 exactly 12. If the residual crackle comes from that
fractional cadence, the integer rates should measurably beat 44100.

Captures are taken at the device rate, so the analysis is told the rate;
otherwise events/s is scaled by the ratio and the comparison is invalid.
"""
import subprocess, io, contextlib
import drive as d
import phase

S = ("C:/Users/Adrian/AppData/Local/Temp/claude/"
     "C--Users-Adrian-Documents-Projects-DVSTablet/"
     "e65e24f8-8262-407d-a6c1-f99b0d27285f/scratchpad/")

# chip label -> actual rate
RATES = [("44.1k", 44100), ("48.0k", 48000), ("96k", 96000)]
REPS = 3


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def events(path, rate):
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        phase.analyse(path, rate=rate)
    out = buf.getvalue()
    ev = pct = None
    for line in out.splitlines():
        if "phase-discontinuity events" in line:
            ev = float(line.split("(")[1].split("/s")[0])
        if "total samples disturbed" in line:
            pct = float(line.split("(")[1].split("%")[0])
    return ev, pct


if __name__ == "__main__":
    d.chip("Buffer size", "2048")
    settle(8)
    d.chip("Engine period", "64")
    settle(8)
    results = {}
    for label, hz in RATES:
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
            f = S + f"rate{hz}_r{r}.raw"
            d.pull(f)
            ev, pct = events(f, hz)
            if ev is not None:
                vals.append((ev, pct))
            print(f"  {label} rep {r}: {ev}/s  {pct}% disturbed", flush=True)
        if vals:
            results[label] = vals
    print()
    print("=== summary (buffer 2048, block 64) ===")
    for label, vals in results.items():
        e = [v[0] for v in vals]
        p = [v[1] for v in vals]
        print(f"  {label:>6}: mean {sum(e)/len(e):5.1f}/s  (min {min(e):4.1f} max {max(e):4.1f})"
              f"   disturbed mean {sum(p)/len(p):.3f}%")
