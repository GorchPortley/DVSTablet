#!/usr/bin/env python3
"""tt.py - one TurnTablet tablet helper instead of ad-hoc adb strings.

Stdlib only (Python 3.13). Every UI action resolves its target from a fresh
`uiautomator dump` by label; nothing taps a hard-coded pixel. Run
`python tools/tt.py --help` for the command list.
"""
import argparse
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from collections import namedtuple

# --- Constants -------------------------------------------------------------
ADB = "C:/Users/adria/AppData/Local/Android/Sdk/platform-tools/adb.exe"
# onn 12 Tablet Pro first (current tablet), then the old Galaxy Tab A SM-T510.
USB_SERIALS = ("6000387K2475002305", "R52N50ZD57N")
WIRELESS = "192.168.0.58:5555"  # onn tablet on DHCP; re-check with `ip addr` if it moves
PKG = "com.turntablet.dvs"
CAPTURE_PATH = "/storage/emulated/0/Android/data/com.turntablet.dvs/files/capture.raw"
LOG_TAG = "TurnTablet"
DEBUG_ACTION = "com.turntablet.dvs.DEBUG"  # W-07: debug builds only
DEBUG_WAIT = 6  # seconds to wait for the app's reply line
UI_DUMP = "/sdcard/tt_ui.xml"
REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_APK = os.path.join(REPO, "app", "build", "outputs", "apk", "release",
                           "app-release.apk")
SCROLL_TRIES = 6  # swipes per direction when a label is not on screen
USB_WARNING = ("warning: the Audio 8 cannot be attached while the tablet is "
               "cabled to the PC")


class Fail(Exception):
    """A user-facing error: printed as `tt: <message>`, exit status 1."""


# --- adb plumbing ----------------------------------------------------------
Res = namedtuple("Res", "rc out err")


def adb_bin():
    if os.path.exists(ADB):
        return ADB
    found = shutil.which("adb")
    if found:
        return found
    raise Fail(f"adb not found at {ADB} and not on PATH")


def adb(*args, serial=None, timeout=60, binary=False):
    cmd = [adb_bin()] + (["-s", serial] if serial else []) + list(args)
    try:
        p = subprocess.run(cmd, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise Fail(f"adb {' '.join(args)} timed out after {timeout}s")
    out = p.stdout if binary else p.stdout.decode("utf-8", "replace").replace("\r\n", "\n")
    return Res(p.returncode, out, p.stderr.decode("utf-8", "replace").replace("\r\n", "\n"))


def list_devices():
    states = {}
    for line in adb("devices").out.splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[0] != "List":
            states[parts[0]] = parts[1]
    return states


_device = None


def device():
    """Resolve the tablet once per run: USB serial if attached, else wireless.
    Returns (serial, is_usb)."""
    global _device
    if _device:
        return _device
    states = list_devices()
    for usb in USB_SERIALS:
        if states.get(usb) == "device":
            _device = (usb, True)
            return _device
    if states.get(WIRELESS) != "device":
        try:
            adb("connect", WIRELESS, timeout=15)
        except Fail:
            pass
        states = list_devices()
    if states.get(WIRELESS) == "device":
        _device = (WIRELESS, False)
        return _device
    why = ""
    for usb in USB_SERIALS:
        if usb in states:
            why = f" (USB {usb} is '{states[usb]}': unlock the tablet / accept the debugging prompt)"
    raise Fail(f"no tablet: USB {'/'.join(USB_SERIALS)} not attached and `adb connect {WIRELESS}` failed{why}. "
               "Wireless resets on every tablet reboot; re-arm with `adb tcpip 5555` while on USB.")


def sh(cmd, timeout=60, binary=False, exec_out=False):
    """Run a shell command on the tablet."""
    return adb("exec-out" if exec_out else "shell", cmd, serial=device()[0],
               timeout=timeout, binary=binary)


def warn_if_usb():
    if device()[1]:
        print(USB_WARNING, file=sys.stderr)


def logcat(*extra):
    """Tag-filtered logcat text with the '--------- beginning of' banners removed."""
    out = sh(f"logcat -d {' '.join(extra)}").out
    return [l for l in out.splitlines() if l.strip() and not l.startswith("--------- beginning of")]


def tag_log():
    return logcat("-s", f"'{LOG_TAG}:*'")


def installed_version():
    out = sh(f"dumpsys package {PKG}").out
    name = re.search(r"versionName=(\S+)", out)
    code = re.search(r"versionCode=(\d+)", out)
    if not name:
        return None
    return f"versionName={name.group(1)} versionCode={code.group(1) if code else '?'}"


# --- UI dump, label resolution, tapping ------------------------------------
Node = namedtuple("Node", "label x y left top right bottom")
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def dump_ui(retries=3):
    """Fresh uiautomator dump -> (labelled nodes, (screen_w, screen_h)).
    The label is the node's text, or its content-desc when it has no text."""
    for _ in range(retries):
        r = sh(f"rm -f {UI_DUMP}; uiautomator dump {UI_DUMP} >/dev/null 2>&1; cat {UI_DUMP}",
               binary=True, exec_out=True)
        try:
            root = ET.fromstring(r.out)
        except ET.ParseError:
            time.sleep(0.5)  # dump failed (app busy animating); try again
            continue
        nodes, w, h = [], 0, 0
        for e in root.iter("node"):
            m = BOUNDS.fullmatch(e.get("bounds", ""))
            if not m:
                continue
            l, t, r_, b = map(int, m.groups())
            w, h = max(w, r_), max(h, b)
            label = " ".join((e.get("text") or e.get("content-desc") or "").split())
            if label and r_ > l and b > t:
                nodes.append(Node(label, (l + r_) // 2, (t + b) // 2, l, t, r_, b))
        return nodes, (w, h)
    raise Fail("uiautomator dump failed 3 times (screen off, or app too busy?)")


def dedupe(nodes):
    out = []
    for n in nodes:
        if not any(o.label == n.label and abs(o.x - n.x) <= 12 and abs(o.y - n.y) <= 12 for o in out):
            out.append(n)
    return out


def match(nodes, label, contains=False):
    """Nodes whose label equals `label` (exact case first, then ignoring case),
    or, with contains=True, whose label contains it."""
    tiers = [lambda t: t == label, lambda t: t.lower() == label.lower()]
    if contains:
        tiers.append(lambda t: label.lower() in t.lower())
    for pred in tiers:
        hits = dedupe([n for n in nodes if pred(n.label)])
        if hits:
            return hits
    return []


def pick(nodes, label, under, contains):
    """-> (status, payload): ('ok', node) | ('none', None) | ('ambiguous', [nodes])."""
    hits = match(nodes, label, contains)
    if under:
        heads = match(nodes, under)
        if not heads:
            return "none", None
        if len(heads) > 1:
            return "ambiguous", heads
        # Like drive.py chip(): take the nearest match below the section header
        # (or on the header's own row, to its right).
        h = heads[0]
        below = [n for n in hits if n.y > h.y + 12
                 or (abs(n.y - h.y) <= 12 and n.left >= h.right)]
        return ("ok", min(below, key=lambda n: (n.y, n.left))) if below else ("none", None)
    if not hits:
        return "none", None
    return ("ok", hits[0]) if len(hits) == 1 else ("ambiguous", hits)


def swipe(screen, direction):
    """Scroll the middle of the screen; coordinates are fractions of the dumped size."""
    w, h = screen
    near, far = int(h * 0.75), int(h * 0.33)
    y1, y2 = (near, far) if direction == "down" else (far, near)
    sh(f"input swipe {w // 2} {y1} {w // 2} {y2} 400")
    time.sleep(0.3)


def locate(label, under=None, contains=False, scroll=True):
    """Find `label` from fresh dumps, scrolling down then back up to look for it.
    Returns the Node; raises Fail if absent or ambiguous."""
    def sig(ns):
        return [(n.label, n.x, n.y) for n in ns]

    def check(nodes):
        status, res = pick(nodes, label, under, contains)
        if status == "ambiguous":
            where = "".join(f"\n  {n.x:>4} {n.y:>4}  {n.label}" for n in res)
            if under:
                raise Fail(f"section '{under}' matches more than one node:{where}")
            raise Fail(f"'{label}' matches more than one node; add --under SECTION:{where}")
        return res if status == "ok" else None

    nodes, screen = dump_ui()
    found = check(nodes)
    if found or not scroll:
        if found:
            return found
        raise Fail(f"'{label}' not on screen" + (f" under '{under}'" if under else "")
                   + " (run `ui` to list labels)")
    moved = 0
    for direction in ("down", "up"):
        if direction == "up":  # swipe back to where we started (dumps are slow, swipes are not)
            for _ in range(moved):
                swipe(screen, "up")
        prev = sig(nodes)
        for _ in range(SCROLL_TRIES):
            swipe(screen, direction)
            nodes, screen = dump_ui()
            found = check(nodes)
            if found:
                return found
            if sig(nodes) == prev:  # nothing moved: edge of the list
                break
            prev = sig(nodes)
            moved += direction == "down"
    raise Fail(f"'{label}' not found" + (f" under '{under}'" if under else "")
               + " after scrolling (run `ui` to list labels)")


def tap_node(node):
    sh(f"input tap {node.x} {node.y}")


# --- Commands --------------------------------------------------------------
def cmd_device(args):
    serial, usb = device()
    print(f"device: {'USB' if usb else 'wireless'} {serial}")
    if usb:
        print(USB_WARNING)
    return 0


def cmd_install(args):
    apk = os.path.abspath(args.apk) if args.apk else DEFAULT_APK
    if not os.path.isfile(apk):
        raise Fail(f"APK not found: {apk} (build it with tools/build.ps1)")
    r = adb("install", "-r", apk, serial=device()[0], timeout=300)
    text = (r.out + r.err).strip()
    print(text)
    if r.rc != 0 or "Success" not in text:
        return 1
    print(installed_version() or "installed, but versionName could not be read")
    return 0


def cmd_launch(args):
    out = sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1").out
    if "No activities found" in out:
        raise Fail(f"{PKG} is not installed (or has no launcher activity)")
    deadline = time.time() + 10
    while time.time() < deadline:
        pid = sh(f"pidof {PKG}").out.strip()
        if pid:
            print(f"running: pid {pid}")
            return 0
        time.sleep(0.5)
    raise Fail(f"{PKG} is not running 10 s after launch (check `crash`)")


def cmd_log(args):
    lines = tag_log()
    if args.grep:
        try:
            rx = re.compile(args.grep)
        except re.error:
            rx = re.compile(re.escape(args.grep))
        lines = [l for l in lines if rx.search(l)]
    if args.tail is not None:
        lines = lines[-args.tail:] if args.tail > 0 else []
    # `--clear` alone only clears; with --grep/--tail it also prints what it clears.
    if lines and (not args.clear or args.grep or args.tail is not None):
        print("\n".join(lines))
    if args.clear:
        sh("logcat -c")
        print("log buffer cleared", file=sys.stderr)
    return 0


def cmd_crash(args):
    lines = logcat("-b", "crash")[-40:]
    if lines:
        print("\n".join(lines))
        return 1
    print("no crashes in the crash buffer")
    return 0


def cmd_ui(args):
    nodes, _ = dump_ui()
    rows = sorted({(n.y, n.x, n.label) for n in nodes})
    printed = 0
    for y, x, label in rows:
        if args.below is not None and y <= args.below:
            continue
        print(f"{x:>4} {y:>4}  {label[:120]}")
        printed += 1
    if not printed:
        print("tt: no labelled nodes" + (f" below y={args.below}" if args.below is not None else ""),
              file=sys.stderr)
    return 0


def cmd_tap(args):
    node = locate(args.label, args.under, args.contains, scroll=not args.no_scroll)
    if args.dry_run:
        print(f"would tap '{node.label}' at {node.x},{node.y}")
        return 0
    tap_node(node)
    print(f"tapped '{node.label}' at {node.x},{node.y}")
    return 0


def cmd_shot(args):
    out = os.path.abspath(args.out or os.path.join(tempfile.gettempdir(), "tt_shot.png"))
    png = sh("screencap -p", binary=True, exec_out=True, timeout=30).out
    if not png.startswith(b"\x89PNG"):
        raise Fail("screencap did not return a PNG (screen off?)")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as f:
        f.write(png)
    print(f"{out} ({len(png)} bytes)")
    return 0


def cmd_capture(args):
    warn_if_usb()
    out = os.path.abspath(args.out)
    sh("logcat -c")
    node = locate(args.pair)
    tap_node(node)
    print(f"tapped '{node.label}', waiting for the capture...")
    wrote, deadline = None, time.time() + args.seconds + 10
    while time.time() < deadline:
        time.sleep(1)
        wrote = next((l for l in tag_log() if "capture: wrote" in l), None)
        if wrote:
            break
    if not wrote:
        raise Fail(f"no 'capture: wrote' in the log after {args.seconds + 10:.0f} s "
                   "(capture failed: no input signal?)")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    r = adb("pull", CAPTURE_PATH, out, serial=device()[0], timeout=90)
    if r.rc != 0 or not os.path.isfile(out) or os.path.getsize(out) == 0:
        raise Fail(f"pull of {CAPTURE_PATH} failed: {(r.out + r.err).strip()}")
    print(wrote.strip())
    print(f"{out} ({os.path.getsize(out)} bytes, float32 stereo LE)")
    return 0


def cmd_cmd(args):
    """W-07: send one command to the debug build's receiver and print its reply."""
    extras = {"cmd": args.dbg}
    if args.dbg == "set":
        extras.update(key=args.key, value=args.value)
    elif args.dbg == "capture":
        extras["pair"] = args.pair
        if args.seconds is not None:
            extras["seconds"] = args.seconds
    elif args.dbg == "tone":
        extras["on"] = args.state
    nonce = os.urandom(4).hex()
    extras["id"] = nonce
    flags = " ".join(f"--es {k} {shlex.quote(str(v))}" for k, v in extras.items())
    # -p makes the broadcast explicit to our package, so Android 8+'s
    # implicit-broadcast limits on manifest receivers do not drop it.
    out = sh(f"am broadcast -p {PKG} -a {DEBUG_ACTION} {flags}").out
    if "Broadcast completed" not in out:
        raise Fail(f"am broadcast failed: {out.strip()}")
    deadline = time.time() + DEBUG_WAIT
    while True:
        for line in tag_log():
            if f'"id":"{nonce}"' in line:
                reply = line.split(f"{LOG_TAG}: ", 1)[-1].strip()
                print(reply)
                try:
                    return 0 if json.loads(reply.split(" ", 1)[1]).get("ok", True) else 1
                except (IndexError, ValueError):
                    return 0
        if time.time() > deadline:
            raise Fail(f"no reply from the app within {DEBUG_WAIT} s: the channel exists only in a "
                       "debug build (release has no receiver), and the app must be running")
        time.sleep(0.3)


def cmd_version(args):
    v = installed_version()
    if not v:
        print(f"{PKG} is not installed")
        return 1
    print(v)
    return 0


# --- CLI -------------------------------------------------------------------
def build_parser():
    p = argparse.ArgumentParser(
        prog="tt.py", formatter_class=argparse.RawDescriptionHelpFormatter,
        description="TurnTablet tablet helper. Uses the USB serial when adb lists it, "
                    "else wireless. UI actions resolve labels from a fresh uiautomator "
                    "dump; they never tap hard-coded pixels.")
    sub = p.add_subparsers(dest="cmd", metavar="COMMAND", required=True)

    def add(name, fn, help, **kw):
        sp = sub.add_parser(name, help=help, description=help, **kw)
        sp.set_defaults(fn=fn)
        return sp

    add("device", cmd_device, "show which connection is used (USB serial, else wireless)")
    sp = add("install", cmd_install, "adb install -r an APK, then print the installed versionName")
    sp.add_argument("apk", nargs="?", help="default: app/build/outputs/apk/release/app-release.apk")
    add("launch", cmd_launch, "start the app and wait up to 10 s for its process")
    sp = add("log", cmd_log, "print the TurnTablet logcat tag (logcat -d -s TurnTablet:*)",
             epilog="--clear alone just clears the buffer; with --grep/--tail it prints "
                    "the selection first, then clears. `log --clear --tail 0` = clear quietly.")
    sp.add_argument("--clear", action="store_true", help="clear the log buffer afterwards")
    sp.add_argument("--grep", metavar="X", help="keep lines matching regex X")
    sp.add_argument("--tail", type=int, metavar="N", help="keep only the last N lines")
    add("crash", cmd_crash, "last 40 lines of the crash buffer; exit 1 if there are any")
    sp = add("ui", cmd_ui, "list visible labels with centre coordinates (x y label)")
    sp.add_argument("--below", type=int, metavar="Y", help="only labels whose centre y is below Y")
    sp = add("tap", cmd_tap, "tap a label resolved from a fresh dump; scrolls to find it; exit 1 if absent")
    sp.add_argument("label")
    sp.add_argument("--under", metavar="SECTION",
                    help="take the nearest LABEL below the SECTION header")
    sp.add_argument("--contains", action="store_true", help="also allow a substring match")
    sp.add_argument("--no-scroll", action="store_true", help="only look at the current screen")
    sp.add_argument("--dry-run", action="store_true", help="resolve and print the target, do not tap")
    sp = add("shot", cmd_shot, "screenshot to a PNG (default: temp dir). Prefer `ui`: it costs "
                               "far fewer tokens than reading an image")
    sp.add_argument("out", nargs="?", help="output .png path")
    sp = add("capture", cmd_capture, "tap a CAPTURE chip in Setup, wait for it, pull capture.raw")
    sp.add_argument("out", metavar="OUT.raw")
    sp.add_argument("--seconds", type=float, default=16,
                    help="expected capture length; gives up after this + 10 s (default 16)")
    sp.add_argument("--pair", default="CAPTURE 5/6", help='chip label (default "CAPTURE 5/6")')
    add("version", cmd_version, "print the installed versionName/versionCode")
    sp = add("cmd", cmd_cmd, "debug builds only: send a command over the app's adb broadcast channel "
                             "and print its one-line reply",
             epilog="state prints `STATE {json}`; set/capture/tone print `ACK {json}` (exit 1 if not ok). "
                    "set keys: rate buffer block queue alignment outoffset format phono ramp "
                    "gain.N inpair.N outpair.N swap.N. A debug APK shares the release applicationId, "
                    "so installing one replaces the release install.")
    dbg = sp.add_subparsers(dest="dbg", metavar="DEBUG_COMMAND", required=True)
    dbg.add_parser("state", help="device, rate and per-deck mode/loaded/playing/position/bpm as JSON")
    d = dbg.add_parser("set", help="apply a Setup-sheet setting (e.g. `set rate 48000`)")
    d.add_argument("key")
    d.add_argument("value")
    d = dbg.add_parser("capture", help="start a loopback capture (as the Setup CAPTURE chip does)")
    d.add_argument("--pair", type=int, default=2, help="input pair 0-3, 0 = inputs 1/2 (default 2 = 5/6)")
    d.add_argument("--seconds", type=float, help="capture length (default: the app's own)")
    d = dbg.add_parser("tone", help="test tone on or off")
    d.add_argument("state", choices=["on", "off"])
    return p


def main(argv=None):
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    args = build_parser().parse_args(argv)
    try:
        return args.fn(args)
    except Fail as e:
        print(f"tt: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
