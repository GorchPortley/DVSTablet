# T-085: Find and fix the remaining background memory leak (heap dump)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | M | opus | medium | tab | T-080 |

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
- [x] Standard (release) build passes; tests pass.

## Hardware test (Adrian)
1. Leave the app in the background (or screen off) for 2 hours, come back: it is still running, no crash.

## Implementation notes (2026-12-15, claude-opus-5-5)
- **Setup:** debug build (`com.turntablet.dvs.debug`, `adb install -r`), library = `Music/TurnTablet Tracks/Bass`
  (6 tracks, read-only grant), Guah/Dokument loaded on decks 1/2, no Audio 8 (tablet cabled to the PC), no Plex.
- **Android 14 freezes the backgrounded app.** A few seconds after HOME, `dumpsys activity processes` shows
  `isFrozen=true`, so nothing runs and the heap cannot change. Readings taken while frozen mean nothing.
  The rest was measured with `am unfreeze --sticky com.turntablet.dvs.debug`.
- **No growing object found in this setup.** Backgrounded and unfrozen, the poll loop running (main thread
  ~4% CPU): `am dumpheap` at +0 and +5 min, reachable objects only: **18,510,110 -> 18,510,515 bytes**
  (+405 B). The raw dump had 994 `DeckUi` / 497 `ArrayList`, all unreachable garbage from the poll loop.
  dumpsys "Heap Alloc" counts garbage too: the real app showed 69.9 MB, then 14.3 MB after one GC.
  So the T-080 "+5 MB/min" readings do not prove a leak. Not reproduced: Audio 8 connected,
  12k-track library, Plex.
- **What the crash does show:** in both OOMs (21:16 and 00:45, the 00:45 one from a build that already had the
  T-080 fix; `kf0`/`ju` match mappings 8734396..03c80d4) the dying coroutine is suppressed
  `[...{Cancelling}, Dispatchers.IO]`. It had already been cancelled and was still inside
  `Library.query`. `refreshLibrary` cancels the previous job, but its query cannot be interrupted, so every call
  made while a query runs started another full-library query in parallel on Dispatchers.IO (up to 64 at once,
  each holding the whole 12k-row result). Callers that can fire repeatedly without a tap: `updateKeyReference`
  (poll loop, ~30 Hz, when the search has `key:match` and the shifted key flickers), `updatePlayed`
  (history facet), `refreshOffline`/Plex jobs.
- **Fix:** `refreshLibrary` runs on `Dispatchers.IO.limitedParallelism(1)` (`browseDispatcher`). At most one query
  runs, plus one queued; a queued job that gets cancelled never starts.
- Tool: `tools/hprof_hist.py`. Histogram or diff of two `hprof-conv`'d dumps; `--live` keeps only
  reachable objects; `--refs`/`--path <Class>` shows the holders.
- Files changed: `DjViewModel.kt`, `tools/hprof_hist.py` (new).
- Build: BUILD SUCCESSFUL; tests 79/79.
- Deviations from the ticket: acceptance 1 is not met. No growing object or holder could be named, because
  the leak did not reproduce in the debug app without the Audio 8, the big library and Plex.
  Acceptance 2 holds for this setup only: the live heap was flat over 5 min, not the full 10 min.
  The fix targets the crash mechanism, not an observed leak. If it still dies: connect over wireless adb with
  the Audio 8 attached, run the debug app with Adrian's setup, `am unfreeze --sticky` it, background it, then
  take two dumps and run `python tools/hprof_hist.py h1.hprof h2.hprof --live`.
