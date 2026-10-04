# T-006: rekordbox-gridded tracks never get a waveform; evicted tracks lose theirs for good

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P1 | S | sonnet | low | no | T-003 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/data/Library.kt`.

## Why
The waveform (`<key>.wf`) is only written by `nativeAnalyze`, and
`ensureDecoded` only calls it when `!entry.analyzed` (`DjViewModel.kt:~715`).
- `RekordboxImporter` sets `analyzed = haveGrid || ...` (`RekordboxImporter.kt:188`),
  so every track imported with a rekordbox grid is "analysed" but has **no
  waveform** — blank overview, scrolling waveform and grid preview, and `peak = 0`.
- `PcmCache.trim` deletes `<key>.wf` with the evicted PCM
  (`TrackDecoder.kt:268`) but the DB still says `analyzed = 1`, so the
  waveform is never rebuilt after the track is decoded again.

## What to change
1. `Library`: add `fun updatePeak(id: Long, peak: Double)` (single-column
   UPDATE, same style as `updateAnalysis`).
2. In `ensureDecoded`, after the decode/touch block and before the existing
   `if (!entry.analyzed)` block, add:
   ```kotlin
   val wfFile = cache.waveformFile(entry.key)
   if (entry.analyzed && !wfFile.exists()) {
       // Grid is trusted (rekordbox or user-edited) - rebuild only the waveform.
       val out = DoubleArray(5)
       if (NativeEngine.nativeAnalyze(pcm.absolutePath, entry.rate, wfFile.absolutePath, out)) {
           if (entry.peak <= 0.0) {
               library.updatePeak(entry.id, out[2])
               entry = entry.copy(peak = out[2])
           }
       }
   }
   ```
   Do not touch `bpm` / `firstBeat` here.
3. Check that `loadToDeck` and `selectTrack` load the waveform **after**
   `ensureDecoded` returns (they do `Waveform.load(cache.waveformFile(...))`);
   if one loads it before, move that load after.

## Do NOT
- Overwrite a rekordbox or user-edited grid.
- Stop `trim` from deleting `.wf` files (regeneration makes that fine).

## Acceptance
- [x] An analysed track with no `.wf` gets one the next time it is decoded; bpm/firstBeat unchanged.
- [x] Standard build passes.

## Verify
- Read the final `ensureDecoded` once and confirm `updateAnalysis` is still only called on the `!analyzed` path.

## Hardware test (Adrian, on the tablet)
1. Load a track that came from the rekordbox stick. After loading, the deck shows an overview and scrolling waveform (first load may take a few extra seconds).
2. Its BPM and grid are the same as before.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (waveform-only rebuild block in `ensureDecoded`), `app/src/main/java/com/turntablet/dvs/data/Library.kt` (`updatePeak`).
- Build: BUILD SUCCESSFUL
- Step 3 check: `selectTrack` and `loadToDeck` both call `Waveform.load` after `ensureDecoded` returns (no change needed). `updateAnalysis` is still only called on the `!entry.analyzed` path in `ensureDecoded`.
- Deviations from the ticket: none
