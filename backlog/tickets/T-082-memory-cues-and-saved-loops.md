# T-082: Memory cues and saved loops (import, show, jump, export)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | opus | medium | yes | T-083 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt` (new table, schema bump with an
onUpgrade that only CREATEs), `data/RekordboxAnlz.kt`, `data/RekordboxImporter.kt`, `data/RekordboxAnlzWriter.kt`,
`data/RekordboxExport.kt`, `data/LibraryBackup.kt`, `DjViewModel.kt`, `ui/DeckPanel.kt`, `ui/Visuals.kt`,
`NativeEngine.kt` / `jni_bridge.cpp` only if a binding is missing (grep first, rule 7; `nativeCueTo` and
`nativeSetLoop` exist), tests under `app/src/test/`.

## Why (Adrian, 2026-12-15)
He prepares tracks in rekordbox with hot cues, memory cues and memory loops ("just in case someone really
prepared jumps on to the decks"). TurnTablet keeps 8 hot cues only: memory cues and saved loops on a
rekordbox stick are dropped on import, and an export can't carry them.

## Format (from Adrian's rekordbox 6 export, 2026-12-15)
- `.DAT` PCOB type 0 (memory list): PCPT entries with hot_cue 0; type 1 = memory cue, type 2 = loop with
  loop_time; linked order words (previous/next, 0xffff at the ends); header word = 1 in the sample.
- `.EXT` PCO2 type 0: PCP2 entries with hot_cue 0; a loop has type 2, loop_time, loop numerator/denominator
  (quantized beats), colour id, comment. rekordbox's sample: a loop at 54.387 s -> 81.861 s and a cue at 0.297 s.
- Keep NEVER-erase rules (CLAUDE.md): the new table is CREATE-only; backups (T-054/T-068) include it.

## What to change
1. **Model + storage:** per track, any number of memory points: `{time, loopEnd?, label, colour}`.
2. **Import:** read memory cues and loops from PCO2 (fallback PCOB) on `+ REKORDBOX USB`; never overwrite
   existing user-made ones (merge by time).
3. **Deck (a new MEMORY tab in the T-083 deck controls):** memory points drawn on both waveforms (thin white/coloured marks, loops as a shaded band),
   a MEMORY row or picker: tap to jump (cue to it; a loop arms and enables it), prev/next memory buttons
   (rekordbox CUE/LOOP CALL style), add/delete at the current position. Respect Q (T-072) and slip (T-073).
4. **Export:** write them back as rekordbox does (PCOB type 0 in the `.DAT`, PCO2 type 0 in the `.EXT`),
   matching the byte layout above; JVM round-trip test.
5. **Library:** the CUES column (T-064) counts hot cues; add memory count to its tooltip/second number.

## Acceptance
- [ ] A rekordbox stick with memory cues and a memory loop imports them; they show on the waveform.
- [ ] Jumping to a memory cue and calling a saved loop work in INT and REL.
- [ ] Exported back to a stick, rekordbox 6 shows the same memory cues and loop.
- [x] Standard build passes; round-trip test passes.

## Hardware test (Adrian)
1. Import the stick with "Revenue" (8 hot cues, a memory cue, a memory loop): all three kinds show on the deck.
2. Call the memory loop while playing: it loops 54.4 s -> 81.9 s. Export, open in rekordbox: same marks.

## Implementation notes (2026-12-15, Opus 5.5)
- Files changed: data/Library.kt (MemoryPoint, `memory_points` table, schema 8 -> 9, CREATE-only),
  data/RekordboxAnlz.kt, data/RekordboxAnlzWriter.kt, data/RekordboxImporter.kt, data/RekordboxExport.kt,
  data/LibraryBackup.kt, DjViewModel.kt, ui/DeckPanel.kt (MEMORY tab), ui/Visuals.kt, test MemoryCuesTest.kt.
- Schema: `CREATE TABLE IF NOT EXISTS memory_points (id INTEGER PRIMARY KEY AUTOINCREMENT, track_id INTEGER NOT NULL,
  position REAL NOT NULL, loop_end REAL, label TEXT NOT NULL DEFAULT '', colour INTEGER NOT NULL DEFAULT 0)` +
  `CREATE INDEX IF NOT EXISTS idx_memory_points_track ON memory_points(track_id)`, in onCreate and `oldVersion < 9`.
- Build: BUILD SUCCESSFUL; tools/test.ps1 83 run, 0 failed (new MemoryCuesTest: 4).
- Deviations from the ticket:
  - Premise detail: memory cues were not dropped on import but stuffed into free hot cue slots; they now go to
    the memory list only. The importer now always streams the `.EXT` cue lists (PCO2 preferred, PCOB fallback).
  - Step 5 (CUES column): `TrackEntry.memoryCount` is filled, but the cell lives in ui/library/TrackList.kt,
    outside this ticket's files: logged in INBOX.
  - Q/slip without new JNI: a memory jump with Q on briefly borrows a hot cue slot (free one first) and goes
    through `nativeJumpToCue`; with SLIP on a memory cue press is a hold via a free slot (`nativeHoldCue`).
    Saved loops: `nativeSetLoop` then the jump; the engine's own slip handles loop rolls.
  - PCOB memory header word: written as the number of memory cues excluding loops (matches the sample's 1).
