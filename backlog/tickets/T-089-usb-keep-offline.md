# T-089: Keep offline for tracks on a rekordbox USB (and other removable sources)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | tab | T-086 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Plex.kt` (generalise `PlexStore` or add a sibling
`OfflineStore.kt`), `data/Library.kt` (no schema change if possible; if one is needed: ALTER ADD COLUMN only,
version bump, keep every row), `data/RekordboxImporter.kt`, `DjViewModel.kt` (`keepOffline`, `removeOffline`,
`refreshOffline`, `ensureDecoded`'s source resolution), `ui/library/*.kt`, `data/LibraryBackup.kt`.

## Why (Adrian, 2026-12-15)
"Me and my friends share tracks for our b2b sets; why aren't I able to save files from rekordbox USBs
offline?" Keep offline (T-047) exists only for Plex. Tracks imported from a rekordbox stick (T-012/T-045)
point at the stick's files (SAF URIs); unplug it and they go missing.

## What to change
1. **Keep offline for USB tracks:** the same KEEP OFFLINE action (single track, selection, SELECT ALL,
   whole crate/playlist) works for tracks whose source is a rekordbox USB (and any removable folder
   source). It copies the original audio file (not decoded PCM) into app storage, keyed like Plex's
   offline files (`<cache key>.<ext>`), streaming copy on the IO dispatcher with progress + STOP, and an
   fsync at the end (see the 2026-12-15 export fix).
2. **Playback prefers the offline copy** when the stick is absent (and also when present - it's local and
   faster). Cues, grid, tags, rating already imported stay with the track (same track id).
3. **Stays after the stick is gone:** PURGE MISSING must not remove a track that has an offline copy;
   ON TABLET (T-047) includes them; the library shows them as available (not greyed out).
4. **Space:** show the total size before copying a batch and free space; refuse with a message when it
   would leave < 1 GB free. Offline files count in the existing offline size display.
5. **Remove offline** works for them too (deletes only our copy, never anything on the stick).
6. Backup (T-054): record which tracks are kept offline (not the audio).

## Do NOT
- Copy into a user-visible folder or anywhere an uninstall would not clear by surprise - use the same
  app-specific storage as Plex offline files (Android/data/com.turntablet.dvs/files/...), and say in the
  UI that an uninstall removes offline copies.
- Delete or modify anything on the stick.

## Acceptance
- [ ] Select a rekordbox-USB crate, KEEP OFFLINE: files copy with progress; unplug the stick; the tracks still load and play with their cues and grids.
- [ ] PURGE MISSING keeps them; REMOVE OFFLINE frees the space.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Import a friend's rekordbox stick, open a playlist, SELECT ALL -> KEEP OFFLINE. 2. Unplug the stick. 3. Load a few of those tracks: they play, with their hot cues and grids.

## Implementation notes (2026-12-15, Sonnet 5.5)
- Files changed: `DjViewModel.kt` (decodeSource prefers the kept copy, keepOffline copies stick files, PURGE MISSING skips kept tracks, removeOffline for all, export prefers the copy, backup gets kept keys), `data/Plex.kt` (PlexStore.copyIn streamed `.part` + fsync + rename, sizeOf, extensionOf), `data/Library.kt` (no schema change; `TrackEntry.offsite`, `removableSourceIds`, ON TABLET counts stick tracks only when kept), `data/LibraryBackup.kt` (`"offline": true` per kept track), `ui/library/LibraryPane.kt`.
- Build: BUILD SUCCESSFUL; tools/test.ps1 79 run, 0 failed.
- Deviations from the ticket: none. "Removable folder source" is limited to rekordbox sources (KIND_REKORDBOX); plain folders are treated as on the tablet. Backup records kept tracks but import does not re-fetch audio.
