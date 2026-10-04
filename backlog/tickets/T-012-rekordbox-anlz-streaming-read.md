# T-012: rekordbox import reads whole .EXT analysis files and export.pdb twice

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | M | sonnet | low | no (a stick to measure) | T-011 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxAnlz.kt`, `app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`.

## Why
For a track whose `.DAT` has no cues, the importer reads the entire `.EXT`
file into memory to look for cues. `.EXT` is mostly colour-waveform data
(~150-500 KB per track); for 2 000 uncued tracks that is hundreds of MB over a
USB stick on Android 11's FUSE layer, plus GC churn. Separately,
`looksLikeRekordbox` reads all of `export.pdb` and then `import` reads it again.

## What to change
1. `RekordboxAnlz`: add `fun parseCues(fc: java.nio.channels.FileChannel): List<Cue>`
   (use the existing cue type). Read the file header (fourcc `PMAI`,
   `len_header` u4 BE, `len_file` u4 BE), seek to `len_header`, then loop: read
   the 12-byte tag header (fourcc, `len_header` u4, `len_tag` u4); if fourcc is
   `PCO2` or `PCOB`, read `len_tag` bytes and hand them to the existing cue
   parsing; otherwise `fc.position(fc.position() - 12 + len_tag)`. Stop at
   `len_file`, on `len_tag < 12`, or past the end.
2. `RekordboxImporter`: open the `.EXT` with
   `contentResolver.openFileDescriptor(uri, "r")` → `FileInputStream(pfd.fileDescriptor).channel`
   and call `parseCues`. Keep the `.DAT` path as it is.
3. `looksLikeRekordbox`: check only that `export.pdb` exists and its first 4
   bytes are `00 00 00 00` with a sane page size at 0x04 (read ≤ 64 bytes), or
   pass the bytes it read on to `import` — whichever is simpler in the code.

## Do NOT
- Change which cues are imported or how slots are assigned.

## Acceptance
- [x] No `.EXT` file is read in full.
- [x] `export.pdb` is read in full exactly once per import.
- [x] Standard build passes (and W-06's tests, if present).

## Hardware test (Adrian)
1. Re-import the stick; import is faster (compare the `rekordbox import:` log line); cues on tracks with only memory cues still appear.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `RekordboxAnlz.kt` (new `parseCues(FileChannel)`; PCOB/PCO2 parsing moved into private `readPcob`/`readPco2` shared with `parse`), `RekordboxImporter.kt` (`.EXT` streamed via `openFileDescriptor`; `looksLikeRekordbox` reads <=64 header bytes).
- Build: BUILD SUCCESSFUL; `tools/test.ps1`: 29 run, 0 failed.
- Deviations from the ticket: `parseCues` uses positional `fc.read(buf, pos)` instead of moving `fc.position`, same result. `.EXT` beats are no longer merged (`dat.beats.ifEmpty { ext.beats }`); the old `parse` never found beats there since `.EXT` carries PQT2, not PQTZ. `looksLikeRekordbox` still falls back to the tree listing if the header check fails. `parseCues` has no unit test (tests are outside this ticket's file list); logged in INBOX.
