# T-058: Sort mode - audition a queue and file each track with big buttons

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | L | sonnet | medium | yes | T-053, T-055 |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/ui/SortScreen.kt`,
`app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` (a SORT button only),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (showing the screen).

## Why
The library pane is built for picking tracks during a set, not for working
through 5000: the crate strip is small chips, filing is a `+` per chip, and
auditioning means finding the preview controls each time. A dedicated screen
turns sorting into "listen -> tap -> next".

## What to change
1. **Entry.** A `SORT` toolbar button in `LibraryPane` (shown when the track
   list is showing and not empty). It snapshots the current `vm.tracks` as the
   queue - typically Unsorted (T-055), or a drilled label, a search, a crate.
   The queue is a snapshot: do **not** re-query it while sorting, or filing from
   Unsorted would shrink the list under Adrian's finger.
2. **Per track.** `selectTrack(t)` (waveform, cover, decode), then
   `preview(t)` and, once loaded, `seekPreview(startAt)`. `startAt` is a
   setting, default 0.33 (jungle and dubstep intros are long). If
   `previewPair < 0`, show the existing "Pick a preview output in Setup first"
   message as a banner and keep working without audio.
3. **Layout** (landscape tablet).
   - Left: artist, title, label, BPM, key, the track's current crates (as
     coloured chips, tap to remove), energy, tags. The overview waveform
     (`selectedWaveform`) with tap-to-seek, and jump buttons `0 25 50 75`.
     Play/pause for the preview.
   - Right: a grid of large buttons, one per user crate, grouped by the part
     of the name before `" / "` with a small header per group (crates without
     a separator go under "Other"). Show the part after the separator on the
     button, with the crate colour (T-057, if present) as its border. A crate
     the track is already in is drawn lit; tapping toggles membership.
   - Below the grid: energy `1 2 3 4 5`, the top 8 tags (T-053's `topTags`) as
     toggles plus a `+ TAG` field.
   - Bottom bar: `BACK`, `UNDO`, `SKIP`, `NEXT`, progress `37 / 412`, `DONE`.
4. **Advance.** A toggle `AUTO-NEXT` (default on, persisted in Settings): adding a
   track to a crate advances to the next track after 300 ms (so the lit
   button is seen). Energy and tags never advance. `SKIP`/`NEXT` advance without
   filing; `BACK` returns to the previous queue item.
5. **Undo.** Keep a stack of actions (add/remove crate, energy, tags), each
   with its before-state; `UNDO` reverts the last one and goes back to that
   track if needed.
6. `Library.cratesOf(trackId): List<Long>` (user crates only) for the lit state.
7. `DONE` (or the end of the queue) stops the preview, closes the screen and
   runs `refreshCrates()` + `refreshLibrary()`.
8. ViewModel holds the state (`sortQueue`, `sortIndex`, `sortMode: Boolean`)
   so T-061 can drive it from a controller.

## Do NOT
- Load onto decks or touch deck playback; only the preview player.
- Re-query the queue while sorting.
- Duplicate filing logic: call the same `Library` functions the library pane uses.

## Acceptance
- [ ] SORT from Unsorted opens the screen; the first track previews from ~1/3 in.
- [ ] Tapping a crate files and advances; the button was lit before advancing.
- [ ] Energy and tags save without advancing; UNDO reverts each kind of action.
- [ ] DONE returns to the library with counts updated.
- [ ] Works (silently) with no preview output configured.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Preview output set, open Unsorted, SORT. Each track starts about a third in through the preview output.
2. File 10 tracks with the crate buttons; set energy on a few; UNDO twice. DONE: Unsorted count dropped by the number filed.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: ui/SortScreen.kt (new), DjViewModel.kt, data/Library.kt (`cratesOf`), ui/LibraryPane.kt (SORT button), MainActivity.kt (shows the screen), data/Settings.kt (two key constants, SORT_AUTO_NEXT / SORT_START_PCT).
- Build: BUILD SUCCESSFUL; tools/test.ps1 66 run, 0 failed.
- Deviations from the ticket: Settings.kt touched for the two key declarations (not in the file list). `preview()` gained an optional `startAt` and now cancels a still-loading earlier preview. Start position is a percent cycled by a START chip (0/15/33/50, default 33). SortScreen is a full-screen Dialog. Crate colour palette duplicated from LibraryPane (private there). Untested on device.
