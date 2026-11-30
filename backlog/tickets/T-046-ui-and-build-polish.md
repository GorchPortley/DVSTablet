# T-046: UI and build polish (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P3 | M | sonnet | low | tab | T-047 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` (confirm timeouts only),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/audio/Devices.kt`, `app/src/main/AndroidManifest.xml`,
`app/src/main/res/` (icon), `app/build.gradle.kts` (debug suffix only).

## Why (from backlog/INBOX.md; confirm each premise first)
1. SetupSheet: choosing an Android-audio input resets the output to the first device.
2. Source and crate delete: the "SURE?" state never times out, so a second tap minutes later deletes. Reset it after ~3 s.
3. `formatTime` uses `String.format` ~800x/s across both decks; build the string by hand.
4. `vm.previewPosition`/`previewPlaying` are read in `DjScreen`'s body, so the whole screen recomposes ~30x/s while a library preview plays. Read them inside a child composable.
5. `setTrackBpm` / `reanalyze` apply the in-memory edit only after a multi-threaded IO write, and `setTrackBpm` writes `firstBeat` from the UI-held entry, so a nudge right after can be overwritten. Use the same `dbWriter` + synchronous `applyTrackEdit` pattern T-022 used.
6. `UsbAudio.connection` is a plain var touched from two threads; make it `@Volatile` or confine it.
7. No app icon in the manifest: add a simple adaptive icon (vector) with the app's accent colour.
8. Debug builds replace the release install (same applicationId and key). Add `applicationIdSuffix = ".debug"` to the debug build type.

## Do NOT
- Touch the audio engine or the library features T-047 adds.

## Acceptance
- [x] Items done; standard build passes.

## Hardware test (Adrian)
1. Setup: pick an Android-audio input; the output stays as chosen.
2. Tap a crate's x once, wait 5 s, tap again: it asks again instead of deleting.
3. The app has an icon in the launcher.

## Implementation notes (2026-11-29, Opus 5.5)
- All 8 premises confirmed and fixed. Files: SetupSheet.kt, LibraryPane.kt, MainActivity.kt, DjViewModel.kt, audio/Devices.kt, AndroidManifest.xml, res/ (adaptive vector icon), build.gradle.kts (debug suffix).
- Deviations: `formatTime` lives in ui/DeckPanel.kt (not in the file list), edited there only. Item 4 also needed LibraryPane's preview params turned into providers (`() -> Boolean/Double`) read inside PreviewBar.
- Build: BUILD SUCCESSFUL (tools/build.ps1).
