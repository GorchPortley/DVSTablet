# T-081: Device Library Plus (exportLibrary.db): export and import

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | L | opus | medium | yes | — |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/data/DeviceLibraryPlus*.kt`,
`data/RekordboxExport.kt`, `data/RekordboxImporter.kt`, `DjViewModel.kt` (status text), `app/build.gradle.kts`
(one dependency, only after Adrian approves the download), tests under `app/src/test/`, `README.md`.

## Why (Adrian, 2026-12-15)
"I'm wondering if we should also include Device Library Plus in the system (both export and read)."
rekordbox 6.8+/7 and newer players (CDJ-3000X, OPUS-QUAD, XDJ-AZ, OMNIS-DUO) use Device Library
Plus: `/PIONEER/rekordbox/exportLibrary.db`, an SQLCipher-encrypted SQLite database. Older players
still read only the legacy `export.pdb` + ANLZ files, which T-036/T-059 already write.

## Step 1 - research, no code (report back before step 2)
- Schema of exportLibrary.db (tables for content/track, artist, album, genre, key, playlist,
  playlist content, cue, my-tag, colour, history; what references ANLZ files) and the SQLCipher
  parameters/key, from public open-source work (pyrekordbox's Device Library Plus support,
  rekordcrate, Deep Symmetry notes). Cite sources. Note how the key is obtained and the licence of
  any code read; do not copy GPL-incompatible code.
- Whether rekordbox and DLP players require the legacy files too, and which wins when both exist.
- The Android dependency needed (e.g. net.zetetic:sqlcipher-android): licence, size, armeabi-v7a
  + arm64 support. **Do not download or add it**: list it and stop for Adrian's OK.

## Step 2 - after approval
1. **Export:** alongside export.pdb, write exportLibrary.db with the same tracks, playlists (T-059
   folders), hot cues and memory cues with colours/comments, beat grid reference, tags/energy (as
   rekordbox does: My Tags / rating / colour) - synced (`sync()`, see the 2026-12-15 export fix).
2. **Import:** `+ REKORDBOX USB` reads exportLibrary.db when present (prefer it; fall back to
   export.pdb), mapping tracks, playlists, cues, grid, tags/rating like T-060.
3. JVM round-trip test: write -> read -> same data.

## Acceptance
- [ ] A TurnTablet stick opens in rekordbox 7 (Device Library Plus) with playlists and hot cues.
- [ ] The same stick still works on a legacy-only player / rekordbox 6.
- [ ] A rekordbox-7-made stick imports with cues and playlists.
- [ ] Standard build passes; round-trip test passes.

## Hardware test (Adrian)
1. Export a crate with hot cues; open the stick in rekordbox 7 and on a DLP player: playlists and hot cues present. Same stick in rekordbox 6: still loads.
