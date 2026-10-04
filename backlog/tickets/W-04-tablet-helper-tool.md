# W-04: `tools/tt.py` — one tablet helper instead of ad-hoc adb strings

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | low | no (tablet on USB to try it) | W-01 |

**Files you may touch:** `tools/tt.py` (new), `CLAUDE.md` (one line in Device facts).

## Why
Past sessions ran ~350 hand-written adb commands: `install -r` + `monkey`
launch + `logcat -c/-d`, `input tap 1865 31` at hard-coded pixels,
`uiautomator dump` piped through long greps, `sleep N` polling,
`pull capture.raw`, `dumpsys package | grep versionName`. Wireless adb failed
repeatedly while USB worked. Blind taps changed settings by accident twice.
`backlog/recovered-tools/drive.py` already does label-based tapping; build on it.

## What to change
Create `tools/tt.py` (stdlib only, Python 3.13) with subcommands:
- `device` — use USB serial `R52N50ZD57N` if `adb devices` lists it, else
  `adb connect 192.168.1.16:5555`. Print which, and on USB warn "the Audio 8
  cannot be attached while the tablet is cabled to the PC". All other
  commands use this resolver.
- `install [apk]` — default `app/build/outputs/apk/release/app-release.apk`;
  `install -r`, then print the installed versionName.
- `launch` — `monkey -p com.turntablet.dvs -c android.intent.category.LAUNCHER 1`,
  then poll `pidof com.turntablet.dvs` (max 10 s).
- `log [--clear] [--grep X] [--tail N]` — `logcat -d -s TurnTablet:*`.
- `crash` — `logcat -d -b crash` (last 40 lines); exit 1 if non-empty.
- `ui [--below Y]` — visible `text` + centre coordinates, one per line (port `dump()` from drive.py).
- `tap LABEL [--under SECTION]` — resolve from a fresh dump and tap; scroll
  and retry like drive.py `chip()`; exit 1 if not found.
- `shot [out.png]` — screencap + pull. Its `--help` says `ui` is cheaper for agents.
- `capture OUT.raw [--seconds 16] [--pair "CAPTURE 5/6"]` — port `capture()` + `pull()` from drive.py.
- `version` — installed versionName.
Constants at the top: adb path, package, capture path, serial, wireless address.

## Do NOT
- Hard-code pixel coordinates.
- Change app code.

## Acceptance
- [ ] `python tools/tt.py --help` lists all subcommands.
- [ ] With the tablet on USB: `device`, `install`, `launch`, `ui`, `log --tail 5`, `version` work.
- [ ] CLAUDE.md Device facts gains: "Use `python tools/tt.py` for adb work."

## Verify
- `python -m py_compile tools/tt.py`.
