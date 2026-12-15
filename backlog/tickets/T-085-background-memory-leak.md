# T-085: Find and fix the remaining background memory leak (heap dump)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P0 | M | opus | medium | tab | T-080 |

**Files you may touch:** whatever the cause needs (name them); `tools/` for a heap-dump helper.

## Why
After T-080 the Java heap still grows ~5 MB/min while the app is in the background (11 -> 90 MB in 5
min, see T-080 notes) and the app crashed with OutOfMemoryError again on 2026-12-15 00:45 (same
stack shape: allocation in Library.query <- browse <- refreshLibrary, on Dispatchers.IO, with the heap
already full). ~1.5 h in the background kills it.

## How (debug build only; Adrian's real app and library must not be touched)
- The debug build has applicationId `com.turntablet.dvs.debug` (T-046), so it installs as a SEPARATE
  app with its own empty library: `tools/build.ps1 -Variant debug`, then
  `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Never install, uninstall or clear
  `com.turntablet.dvs` (CLAUDE.md "NEVER erase"). Leave the debug app installed afterwards.
- Reproduce in the debug app (load a few tracks from a folder it can read, e.g. Music/ via the folder
  picker is interactive - if no library is possible, the leak may still show with an empty library),
  background it (HOME), watch `dumpsys meminfo com.turntablet.dvs.debug` grow, then
  `adb shell am dumpheap com.turntablet.dvs.debug /data/local/tmp/h1.hprof` twice a few minutes
  apart, pull them, convert with `hprof-conv` (SDK platform-tools), and compare dominators/retained
  sizes (e.g. a small Python hprof reader, or Android Studio's analyser if available headless). Name
  the class that grows and who holds it.
- Suspects from T-080: anything still running in the poll loop while stopped, refreshLibrary being
  re-launched repeatedly (the OOM stack), flows/collectors, Compose snapshot state written while no
  frames run, history/key/recorder/zone status, Plex/offline jobs.

## Acceptance
- [ ] The growing object and its holder are named in the notes, with before/after heap numbers.
- [ ] Debug app backgrounded 10 min: Dalvik heap stays within ~20 MB of where it started.
- [ ] Standard (release) build passes; tests pass.

## Hardware test (Adrian)
1. Leave the app in the background (or screen off) for 2 hours, come back: it is still running, no crash.
