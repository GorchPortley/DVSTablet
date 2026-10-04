# T-003: A half-decoded track can be loaded and analysed as if complete

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P0 | S | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
`TrackDecoder.decode` writes straight into the final cache file
(`FileOutputStream(dest)`, `TrackDecoder.kt:82`) and `PcmCache.has()` is
`exists() && length() > 0` (`:248`). So while one coroutine is decoding:
- selecting a track starts a prefetch decode (`selectTrack`, `DjViewModel.kt:~664`);
  pressing LOAD (or `analyzePending`) for the same track sees `has() == true`,
  mmaps a **truncated** file (deck plays the first seconds only) and
  `nativeAnalyze` runs on it, saving a wrong BPM/grid with `analyzed = true`;
- two decodes of the same key each truncate-and-write the same file;
- a crash or kill mid-decode leaves a partial file that `has()` trusts forever.
`prefetchJob?.cancel()` does not stop a running decode either, so browsing
quickly stacks up concurrent MediaCodec decodes competing with the USB thread.

## What to change
1. In `TrackDecoder.decode`: decode into `File(dest.parentFile, dest.name + ".part")`.
   On success, `part.renameTo(dest)` (on Linux this atomically replaces); if
   rename returns false, delete `part` and return null. On any failure delete
   `part` (not `dest`). The existing `runCatching { dest.delete() }` (`:155`)
   becomes `part.delete()`.
2. Give `decode` an optional `isCancelled: () -> Boolean = { false }` parameter;
   check it once per output buffer and abort (delete `.part`, return null) when true.
3. In `DjViewModel`: add
   `private val decodeLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()`
   and wrap the body of `ensureDecoded` in
   `decodeLocks.getOrPut(t.key) { Mutex() }.withLock { ... }`. If `ensureDecoded`
   is not a `suspend fun`, make it one (all callers are already in coroutines —
   check with grep) or use `synchronized(lockObj)` instead.
4. The prefetch in `selectTrack` passes `isCancelled = { !isActive }` down to
   `decode` (thread the parameter through `ensureDecoded`).
5. `PcmCache.trim` lists `*.pcm` only, so `.part` files are already ignored —
   add a one-time cleanup in `PcmCache` init that deletes `*.part` files older than 1 hour.

## Do NOT
- Change the PCM format, cache key, or cache budget.

## Acceptance
- [x] No code writes to `pcmFile(key)` directly; only `rename` produces it.
- [x] Two concurrent `ensureDecoded` calls for one key decode once.
- [x] Standard build passes.

## Verify
- `grep -n "FileOutputStream" TrackDecoder.kt` shows the `.part` file.
- Reason through: select track A (prefetch starts) → LOAD A immediately → the load waits on the mutex, then finds a complete file.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket:
  - `reanalyze()` (DjViewModel) also calls `TrackDecoder.decode` directly; its decode is now wrapped in the same per-key `decodeLocks` mutex (with a `has()` re-check inside) so it cannot write the same `.part` as a concurrent prefetch.
  - `ensureDecoded` now takes `(t, onProgress, isCancelled)`; the one trailing-lambda caller (`loadToDeck`) now passes `onProgress = { ... }` by name, since a trailing lambda would otherwise bind to `isCancelled`.
  - The `isCancelled` check is at the top of each decode loop pass (at most once per output buffer), so it also fires while the codec is returning no output.
