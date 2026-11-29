# T-036: Write a rekordbox-compatible USB stick from the tablet

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | L | opus | high | yes (a CDJ/XDJ, or rekordbox desktop as a first check) | — |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/data/RekordboxExport.kt`,
new `app/src/main/java/com/turntablet/dvs/data/RekordboxPdbWriter.kt`,
new `app/src/main/java/com/turntablet/dvs/data/RekordboxAnlzWriter.kt`,
new tests under `app/src/test/java/com/turntablet/dvs/data/`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (the export job only),
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` (the button and progress),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (the folder-picker launcher),
`README.md` (a new "Exporting to a stick" section).

## Why
The tablet can read a rekordbox stick (`+ REKORDBOX USB`) but cannot make one.
Adrian wants to prepare a stick for a club's CDJs from the tablet, from his
crates and Plex playlists, with the tempo, grids and cues already set here -
no laptop and no rekordbox.

## What exists to build on
- `RekordboxPdb.kt` reads `export.pdb` (DeviceSQL pages: tracks, artists,
  albums, genres, keys, playlist tree and entries). `RekordboxAnlz.kt` reads
  `ANLZ0000.DAT`/`.EXT` (PQTZ beat grid, PCOB/PCO2 cues). Their JVM tests
  (`RekordboxPdbTest`, `RekordboxAnlzTest`) already build synthetic files from
  the spec - a writer can be checked by reading its output back with these.
- `tools/measure/pdbcheck.py` is an independent port of the PDB reader; run it
  on the writer's output as a second opinion.
- Format reference: Deep Symmetry's analysis,
  https://djl-analysis.deepsymmetry.org/rekordbox-export-analysis/exports.html and
  https://djl-analysis.deepsymmetry.org/rekordbox-export-analysis/anlz.html,
  and the Kaitai structs `rekordbox_pdb.ksy` / `rekordbox_anlz.ksy` in
  https://github.com/Deep-Symmetry/crate-digger. The local copies in
  `reference/` are git-ignored, so a cloud checkout does not have them.
- Prior art for writing: https://github.com/kimtore/rex (Go). Its author says
  rekordbox opens its files and warns against using them at a gig - read it for
  layout details, do not assume it is CDJ-proof.
- No mature open-source writer exists. Expect to iterate against hardware.

## What to build (in stages; each stage is shippable on its own)

### Stage 1 - tracks and playlists play on a CDJ
1. A stick picker: `ActivityResultContracts.OpenDocumentTree()` with a
   persistable **write** grant. All file I/O through `DocumentFile`/
   `ContentResolver` (FAT32/exFAT stick on Android 11's FUSE layer).
2. Layout on the stick:
   - audio under `/Contents/<Artist>/<Album>/<file>` (sanitise FAT-illegal
     characters `\ / : * ? " < > |`, trim trailing dots/spaces, keep paths
     under ~240 chars);
   - `/PIONEER/rekordbox/export.pdb`;
   - `/PIONEER/USBANLZ/P<3 hex>/<8 hex>/ANLZ0000.DAT` per track (the path is
     stored in the track row's analyze path and in the DAT's PPTH tag).
3. `RekordboxPdbWriter`: 4096-byte pages, the file header listing every table
   type rekordbox writes (with empty tables where there is nothing to put -
   players are reported to reject databases with tables missing), row-offset
   groups of 16 with presence flags at the page end, DeviceSQL strings (short
   ASCII, long ASCII, UTF-16LE). Tables to fill: tracks, artists, albums,
   genres, keys, labels, playlist tree, playlist entries.
   Track rows must carry the real file's sample rate, bitrate, duration, file
   size, tempo (BPM x 100), key id, file path and analyze path.
4. `RekordboxAnlzWriter`: `ANLZ0000.DAT` with PMAI header, PPTH (file path)
   and PQTZ (beat grid generated from our `bpm` + `first_beat` for the track's
   whole length).
5. Export source: the selected crate, Plex playlist or collection. Plex tracks
   are taken from the offline store (`PlexStore`); fetch any that are missing
   first, as KEEP OFFLINE does.
6. Write audio and ANLZ files first and `export.pdb` last, so a stick pulled
   mid-export has no database pointing at missing files. Progress on the
   status line, cancellable, and a summary at the end ("41 tracks, 2
   playlists, 3 skipped: ...").
7. Formats: CDJs play MP3, AAC/M4A, WAV and AIFF everywhere; FLAC only on
   newer players. Copy FLAC as-is but say in the summary that older players
   will refuse it. Skip anything else and list it.

### Stage 2 - cues and waveforms
8. PCOB (hot cues A-H from our slots 1-8) in the DAT, PCO2 + the extended cue
   form in `ANLZ0000.EXT`.
9. Preview waveform (PWAV, and the tiny PWV2) in the DAT, and the detail
   waveform (PWV3, PWV5 colour if feasible) in the EXT, built from our
   existing three-band waveform data.

### Out of scope
- `exportExt.pdb` / the encrypted database newer players (CDJ-3000X, Opus
  Quad) prefer. Note in the README that those players are untested.
- Writing to a stick that already holds a rekordbox export: refuse in stage 1
  ("stick already has a rekordbox library") rather than merging.

## Do NOT
- Change the reader (`RekordboxPdb.kt`, `RekordboxAnlz.kt`, `RekordboxImporter.kt`)
  except to fix a bug the round-trip tests expose; note any such fix in `INBOX.md`.
- Touch the audio engine, `caiaq.cpp` or the decoder.
- Bump the version (delivery is `/ship` or `tools/cloud-build.sh`).

## Acceptance
- [x] Round-trip JVM tests: a library written by the writer reads back through
      `RekordboxPdb` / `RekordboxAnlz` with the same tracks (title, artist,
      album, BPM, key, duration, path), playlists in order, beat grid and (stage 2) cues.
- [x] `tools/measure/pdbcheck.py` parses the written `export.pdb` without errors.
- [ ] Re-importing the exported stick with `+ REKORDBOX USB` reproduces the crate.
- [x] Standard build passes; `tools/test.ps1` (or `./gradlew :app:testDebugUnitTest`) passes.

## Hardware test (Adrian)
1. Export a small crate (5 tracks, one MP3, one FLAC, one with cues) to an empty FAT32 stick.
2. Plug the stick into a computer with rekordbox: it appears under Devices, the playlist lists the tracks.
3. Plug it into a CDJ/XDJ: browse by playlist, load each track; it plays from the start, BPM shows, the beat grid lines up with the kick.
4. (Stage 2) Hot cues A-H are where they were set on the tablet; the waveform shows on the player.
5. Note the player model and firmware in this ticket with the result.

## Implementation notes (2026-11-29, Opus 5.5)
- Stages in: **stage 1 and stage 2** (tracks, playlist, PQTZ grid; PCOB/PCO2 hot cues A-H;
  PWAV, PWV2, PWV3, PWV5). Not written: PVBR, PWV4, PSSI, exportExt.pdb.
- Files changed: new `data/RekordboxPdbWriter.kt`, `data/RekordboxAnlzWriter.kt`,
  `data/RekordboxExport.kt`, tests `RekordboxWriterTest.kt`, `RekordboxExportTest.kt`;
  `DjViewModel.kt` (export job block), `ui/LibraryPane.kt` (EXPORT USB / STOP EXPORT),
  `MainActivity.kt` (folder picker with a write grant), `README.md` ("Exporting to a stick").
- Build: BUILD SUCCESSFUL; `:app:testDebugUnitTest` all green.
- pdbcheck.py parses a written 700-track export.pdb (20 tables, multi-page) without errors;
  its PCP2 comment offset is stale (INBOX).
- Format sources: djl-analysis exports/anlz pages, crate-digger `.ksy`, kimtore/rex (undecoded
  track/page constants, index-page layout, colour and column rows), rekordcrate `anlz.rs`.
  The ksy comments say PQTZ 0x80000 and PWAV/PCPT 0x10000; djl-analysis and rekordcrate say
  0x00800000 and 0x00100000 - went with the latter two.
- Deviations from the ticket: the export source is the open crate / Plex playlist / Plex
  collection, one playlist per export. A cancelled export writes no database; audio already
  copied in full is reused by the next export. Re-import with `+ REKORDBOX USB` not run (no
  tablet or stick here), so that box stays open.
