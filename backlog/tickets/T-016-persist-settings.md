# T-016: Settings and the library view reset — persist them and auto-connect

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt` (new),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` (only to take list
scroll state as a parameter instead of creating it).

(Rescoped 2026-11-29 at Adrian's request: library/page state added; the T-001
dependency dropped - T-001's code is in, only its hardware test is pending.)

## Why
Adrian: "library view resets when you leave, settings are not saved on close."
1. There is no settings store. Control record, phono, per-deck input/output
   pairs, input trims, channel swaps, preview output pair, sample rate,
   buffer/block/queue settings and alignment/offset overrides all reset on
   each launch, and the Audio 8 must be reconnected by hand through Setup.
2. The library forgets where you were. `libraryView` and `zoomSeconds` are
   plain `remember` in `DjScreen` (MainActivity.kt); the track and group lists
   create their `LazyColumn` state inside `LibraryPane`, so switching to MIX
   and back scrolls to the top; and facet / opened group / source / crate /
   sort are lost when the app restarts.

## What to change
1. `data/Settings.kt`: thin wrapper over
   `context.getSharedPreferences("settings", MODE_PRIVATE)` with typed get/put
   helpers and key constants.
2. Device/audio settings, in `DjViewModel`: find every setter for the settings
   in Why 1 (grep `NativeEngine.nativeSet`, the `apply...` functions, the Setup
   callbacks). After it applies a value, save it. Also save the last NI device's
   `productId` and the last Android-audio output/input ids.
   In `init` (after `nativeInit`), load saved values into the ViewModel state and
   apply them to the engine with the same native calls the setters use.
3. Auto-connect at startup: if `UsbManager.deviceList` has a device with vendor
   `0x17cc` and the saved `productId`, and `usbManager.hasPermission(device)`,
   call `connectNativeInstruments(app, device, savedRate)`. Never open a
   permission dialog at startup.
4. Library state, saved on change and restored in `init`: `facet`, `drill`,
   active source id, active crate id, `sortBy`. Restore by id; if the source or
   crate no longer exists, fall back to "All" without error. Do not persist the
   search term.
5. Page state: move `libraryView` and `zoomSeconds` into the ViewModel as
   persisted state. Hoist the track-list and group-list `LazyListState`s to
   `DjScreen` (or the ViewModel) so switching MIX -> LIBRARY -> MIX keeps the
   scroll position; save the first visible index of the track list with the
   library state so it also survives a restart (restore it once the list loads;
   clamp to the list size).

## Do NOT
- Persist transient state: deck positions, loaded tracks, test tone, capture,
  the selected track, the search term.
- Name a function `setX` where `x` is a `mutableStateOf` property (CLAUDE.md rule 6).
- Touch the Plex preferences (`PlexPrefs`) - they already persist.

## Acceptance
- [ ] Each setting in Why 1 survives force-stop and relaunch.
- [ ] LIBRARY -> MIX -> LIBRARY keeps facet, opened group and scroll position.
- [ ] Relaunch reopens the view (MIX or LIBRARY) and library state that was left.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Set control record, routing, trims and buffer to non-defaults. Force-stop the app and reopen: all restored.
2. In LIBRARY, open ARTISTS, open an artist, scroll down. Switch to MIX and back: same artist, same scroll position. Force-stop and reopen: back in LIBRARY on that artist.
3. With the Audio 8 attached and permission granted before, reopening connects automatically.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: DjViewModel.kt, data/Settings.kt (new), MainActivity.kt, ui/LibraryPane.kt (two LazyListState params only).
- Build: BUILD SUCCESSFUL
- Other acceptance boxes need the tablet; not ticked.
- Deviations from the ticket: none. Saved source/crate ids resolve after their lists load (fall back to All if gone). Track list scrolls to top on facet/group/source/crate/sort change.
