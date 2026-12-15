# T-080: App crashes with OutOfMemoryError after running a while

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P0 | M | opus | medium | tab | — |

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
- [ ] The crash frames are retraced and named in the notes, with the cause.
- [ ] Java heap stays flat (within ~20 MB) after loading 20 tracks and backgrounding 10 times.
- [ ] Standard build passes; tests pass.

## Hardware test (Adrian)
1. Use the app normally for an evening (load lots of tracks, browse, sort, background it): no crash.
