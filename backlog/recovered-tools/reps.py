"""Repeat each candidate config so run-to-run variance does not get
mistaken for an effect. Identical configs have measured anywhere from 2.0
to 7.0 events/s, so a single capture cannot rank two settings."""
import subprocess, sys
import drive as d
import phase

S = ("C:/Users/Adrian/AppData/Local/Temp/claude/"
     "C--Users-Adrian-Documents-Projects-DVSTablet/"
     "e65e24f8-8262-407d-a6c1-f99b0d27285f/scratchpad/")

BLOCKS = ["32", "64", "128", "256"]
REPS = 3


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def events(path):
    """events/s from a capture, reusing phase.py's analysis."""
    import io, contextlib
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        phase.analyse(path)
    for line in buf.getvalue().splitlines():
        if "phase-discontinuity events" in line:
            return float(line.split("(")[1].split("/s")[0])
    return None


if __name__ == "__main__":
    assert d.chip("Buffer size", "2048"), "buffer"
    settle(8)
    results = {}
    for blk in BLOCKS:
        assert d.chip("Engine period", blk), f"block {blk}"
        settle(18)
        vals = []
        for r in range(REPS):
            if not d.capture():
                print(f"blk{blk} rep{r}: capture failed")
                continue
            f = S + f"blk{blk}_r{r}.raw"
            d.pull(f)
            e = events(f)
            if e is not None:
                vals.append(e)
            print(f"  blk {blk} rep {r}: {e}/s", flush=True)
        if vals:
            results[blk] = vals
            print(f"blk {blk}: mean {sum(vals)/len(vals):.1f}/s  {vals}", flush=True)
    print()
    print("=== summary (buffer 2048) ===")
    for blk, vals in results.items():
        print(f"  block {blk:>4}: mean {sum(vals)/len(vals):5.1f}/s   "
              f"min {min(vals):5.1f}  max {max(vals):5.1f}")
