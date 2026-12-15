# T-080: App crashes with OutOfMemoryError after running a while

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | M | opus | medium | tab | — |

**Files you may touch:** whatever the cause needs (name them in the notes); `tools/` for a retrace helper.

## Found (tablet crash buffer, 2026-12-14 21:16:29, PID 22419 = build of e3bdc64, T-074 WSOLA key lock)
`java.lang.OutOfMemoryError: Failed to allocate a 120 byte allocation ... target footprint 536870912,
growth limit 536870912` on `DefaultDispatcher-worker-31` (a Dispatchers.IO coroutine, suppressed
`[... Cancelling]@..., Dispatchers.IO`). Obfuscated frames: `ie0.q(163) <- ie0.e(568) <- qt.q(1199)
<- ib.h(7) <- rq.run(113)`. The whole crash buffer is in `backlog/T-080-oom-crashlog.txt`.
The 512 MB Java heap was full: something grows without bound (or one huge allocation repeats).

## What to do
1. **Deobfuscate:** the frames belong to commit e3bdc64's R8 mapping. Check out e3bdc64 in a
   scratch worktree, run the standard build there, and retrace the frames with
   `app/build/outputs/mapping/release/mapping.txt` (R8 retrace from the SDK cmdline-tools / the
   Gradle cache, or by hand). Add `tools/retrace.ps1` (mapping + stack -> readable) and keep each
   shipped build's mapping (e.g. copy it to `dist/mapping-<commit>.txt`, git-ignored, by build.ps1)
   so this is quick next time.
2. **Find what grows.** Suspects added recently, all on Dispatchers.IO: T-068 AutoBackup (builds the
   whole export JSON in memory and hashes it, on every onStop), T-069 history polling/inserts,
   T-064/T-071 re-querying the 12k-track library, T-059/T-054 export/import, Plex offline fetch,
   waveform/overview bitmaps per track load, preview decode buffers. Read the code for unbounded
   lists/caches, leaked coroutines (a `while(true)` or repeated `launch` per poll), bitmaps never
   recycled, `ByteArray` reads of whole files.
3. **Measure (read-only adb is allowed; never install, uninstall or clear data):**
   `adb shell dumpsys meminfo com.turntablet.dvs` before/after loading 20 tracks, browsing the
   library, and backgrounding the app a few times; report Java heap growth per action.
4. **Fix** the cause(s), and cap anything that can grow (LRU limits for waveform/bitmap caches,
   streaming the backup JSON to the file instead of building a String, etc.).
5. Add `android:largeHeap` only if a legitimate working set needs it, and say why - it is not a fix
   for a leak.

## Acceptance
- [x] The crash frames are retraced and named in the notes, with the cause.
- [ ] Java heap stays flat (within ~20 MB) after loading 20 tracks and backgrounding 10 times.
- [ ] Standard build passes; tests pass.

## Hardware test (Adrian)
1. Use the app normally for an evening (load lots of tracks, browse, sort, background it): no crash.

## Implementation notes (2026-12-14, claude-opus-5-5)
- **Retrace** (e3bdc64 mapping, R8 retrace from AGP's builder jar): `ie0.q(163)` = `Library.query(Library.kt:556)` <- `ie0.e(568)` = `Library.browse(Library.kt:437)` <- `qt.q(1199)` = `DjViewModel$refreshLibrary$1.invokeSuspend(DjViewModel.kt:986)`. That is only where the last 120-byte allocation failed (the victim); the heap was already full.
- **Cause (measured on the onn, read-only dumpsys meminfo, current feature/plex build):** in the foreground and idle the Java heap is flat (~7.5 MB live after the GC dumpsys forces, 22:02-22:04 and 22:10-22:11). Backgrounded (HOME) or screen off it grows ~13 MB per 20 s and never comes back: 7.5 -> 21 -> 34 -> 47 -> 52 MB in 80 s (an earlier backgrounded run did 5 -> 46 MB over ~3 min). That reaches the 512 MB limit in roughly 15-30 min, which matches "open, idle" plus a screen timeout. While the activity is stopped Compose's frame clock is paused, and the ~30 Hz poll loop kept writing `decks`/preview state every tick (signal level noise changes `DeckUi` each tick). Those changes are retained until a frame runs. A heap dump could not be taken because SELinux blocks streaming `am dumpheap`, and writing it to device storage is off limits. So the Compose-internal holder is inferred, not seen.
- **Fix:** `DjViewModel.uiStarted` (onUiStarted/onUiStopped from `MainActivity.onStart/onStop`). The poll loop still polls, so played-time history, key reference and the device check keep running, but it writes no display state while stopped. The internal-mixer meter loop (20 Hz state writes) is gated the same way.
- No `largeHeap`: the working set is ~8-30 MB.
- Retrace tooling: `tools/retrace.ps1 -Mapping <file> -Stack <file|stdin>`. `tools/build.ps1` now copies each release mapping to `dist/mapping-<commit>.txt` (git-ignored).
- Files changed: `DjViewModel.kt`, `MainActivity.kt`, `ui/MixerPanel.kt` (one line, not colour code), `tools/retrace.ps1` (new), `tools/build.ps1`, `.gitignore`.
- Heap after the fix is not measured: installing is not allowed this session. Acceptance 2 is left for the hardware test. Quick check: background the app for 2 min, then `adb shell dumpsys meminfo com.turntablet.dvs | grep "Dalvik Heap"`. It should stay near 8 MB, not climb ~40 MB/min.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: suspects in step 2 (backup, history, library queries) were not changed; measurement pointed at the stopped-UI poll writes instead.

## Measured after the fix (2026-12-14, onn, app in background via HOME, dumpsys meminfo)
Dalvik heap alloc: foreground ~11 MB; background +1 min ~45 MB, +2 min ~49 MB, +3 min ~80 MB,
+4 min ~85 MB, +5 min ~90 MB (test stopped by Adrian). Before the fix it grew ~39 MB/min without
end; now ~5 MB/min after the first minute. Much slower, but still growing: at that rate 512 MB is
reached in roughly 1.5 h in the background. Follow-up needed: find what else accumulates while
stopped (candidates: the still-running poll loop's non-display work, history/key-reference
updates, recorder status, Plex/offline jobs) - ideally with a heap dump from a debuggable build.
