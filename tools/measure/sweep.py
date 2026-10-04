import subprocess, sys, time
from pathlib import Path
import drive as d

S = Path(__file__).parent

# (label, rate, buffer, block, queue)
CONFIGS = [
    ("base_768_32", None, "768", "32", None),
    ("buf2048", None, "2048", "32", None),
    ("buf4096", None, "4096", "32", None),
    ("buf2048_blk128", None, "2048", "128", None),
    ("buf2048_blk256", None, "2048", "256", None),
    ("buf2048_q8", None, "2048", "32", "8"),
]


def settle(sec):
    subprocess.run([d.ADB, "-s", d.DEV, "shell", f"sleep {sec}; true"],
                   capture_output=True, timeout=sec + 40)


def run(name, rate, buf, blk, q):
    if rate:
        assert d.chip("Sample rate", rate), f"rate {rate}"
        settle(6)
    if buf:
        assert d.chip("Buffer size", buf), f"buffer {buf}"
        settle(6)
    if blk:
        assert d.chip("Engine period", blk), f"block {blk}"
        settle(6)
    if q:
        assert d.chip("Output queue depth", q), f"queue {q}"
        settle(6)
    settle(14)
    st = d.stats()
    ok = d.capture()
    if not ok:
        print(f"{name}: CAPTURE FAILED")
        return
    d.pull(str(S / (name + ".raw")))
    print(f"### {name}")
    if st:
        print("    " + st.split("TurnTablet: ")[-1])


if __name__ == "__main__":
    for cfg in CONFIGS:
        try:
            run(*cfg)
        except AssertionError as e:
            print(f"{cfg[0]}: could not set {e}")
