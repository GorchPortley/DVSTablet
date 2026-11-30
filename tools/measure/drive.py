"""Drive the TurnTablet setup sheet over adb, by label rather than by
hard-coded pixel. Blind taps have twice changed settings by accident in
this project; every tap here is resolved from a fresh UI dump."""
import re, subprocess, sys, time

ADB = "C:/Users/adria/AppData/Local/Android/Sdk/platform-tools/adb.exe"
DEV = "6000387K2475002305"  # onn 12 Tablet Pro over USB; wireless is 192.168.0.58:5555
PKG = "com.turntablet.dvs"
CAP = "/storage/emulated/0/Android/data/com.turntablet.dvs/files/capture.raw"

NODE = re.compile(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')


def sh(*args, timeout=90):
    return subprocess.run([ADB, "-s", DEV] + list(args), capture_output=True,
                          text=True, timeout=timeout).stdout


def dump():
    sh("shell", "uiautomator dump /sdcard/d.xml >/dev/null 2>&1")
    xml = sh("shell", "cat /sdcard/d.xml")
    out = []
    for m in NODE.finditer(xml):
        t, x1, y1, x2, y2 = m.group(1), *map(int, m.groups()[1:])
        if t:
            out.append((t, (x1 + x2) // 2, (y1 + y2) // 2, y1))
    return out


def tap(x, y):
    sh("shell", f"input tap {x} {y}")


def swipe(y1, y2):
    sh("shell", f"input swipe 950 {y1} 950 {y2} 400")


def find(nodes, text, exact=True):
    for t, x, y, top in nodes:
        if (t == text) if exact else (text in t):
            return x, y, top
    return None


def chip(section, label, tries=6):
    """Tap `label` inside the row belonging to `section`."""
    for _ in range(tries):
        nodes = dump()
        head = find(nodes, section)
        if head:
            hy = head[2]
            # Chips sit below the header; take the nearest match under it.
            best = None
            for t, x, y, top in nodes:
                if t == label and top > hy and (best is None or top < best[2]):
                    best = (x, y, top)
            if best and 70 < best[1] < 1120:
                tap(best[0], best[1])
                return True
        swipe(900, 400)
    return False


def scroll_to(section, tries=8):
    for _ in range(tries):
        nodes = dump()
        if find(nodes, section):
            return True
        swipe(900, 400)
    return False


def capture(pair_label="CAPTURE 5/6", seconds=16):
    sh("logcat", "-c")
    nodes = dump()
    c = find(nodes, pair_label)
    if not c:
        if not scroll_to(pair_label):
            return False
        nodes = dump()
        c = find(nodes, pair_label)
    tap(c[0], c[1])
    sh("shell", f"sleep {seconds}; true", timeout=seconds + 40)
    return "capture: wrote" in sh("logcat", "-d", "-s", "TurnTablet:*")


def pull(dest):
    subprocess.run([ADB, "-s", DEV, "pull", CAP, dest], capture_output=True, timeout=90)


def stats():
    log = sh("logcat", "-d", "-s", "TurnTablet:*")
    lines = [l for l in log.splitlines() if "caiaqstat" in l]
    return lines[-1] if lines else ""
