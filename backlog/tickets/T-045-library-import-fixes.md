# T-045: Library and rekordbox import fixes (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`,
`app/src/main/java/com/turntablet/dvs/data/RekordboxPdb.kt`, `app/src/main/java/com/turntablet/dvs/data/Scanner.kt`,
`app/src/main/java/com/turntablet/dvs/data/Library.kt` (`onUpgrade` only), `tools/measure/pdbcheck.py`,
tests under `app/src/test/java/com/turntablet/dvs/data/`.

## Why (from backlog/INBOX.md; confirm each premise first)
1. `RekordboxPdb.kt` ~line 88: `trimEnd('<raw NUL>')` puts a literal 0x00 in the source, so git treats the file as binary. Use `'\u0000'`.
2. rekordbox TreeResolver does N+1 `DocumentFile` queries per directory. Use one `DocumentsContract` children query with display names per directory, with NFC normalisation of names (Mac-prepared sticks). Same for `Scanner`'s walk.
3. rekordbox import progress launches a Main coroutine per track: throttle to ~10 updates/s.
4. `Scanner.kt`: `METADATA_KEY_SAMPLERATE` is API 31+; on the tablet (API 30) it is always absent. Don't rely on it (leave rate for the decoder to set) and avoid the pointless upsert.
5. `Library.kt` `onUpgrade`: `LIKE` with an unescaped prefix (`_` is a wildcard). Escape it as `tracksUnder` does.
6. Test gap: `RekordboxAnlz.parseCues(FileChannel)` has no test; write the existing fixtures to a temp file and assert it equals `parse(...).cues` (incl. truncated file and zero-length section).
7. `tools/measure/pdbcheck.py`: reads the PCP2 comment at +44/+48 (should be +40/+44, as RekordboxAnlz and rekordcrate do) and hard-codes `rb/export.pdb`. Fix the offsets; take the path as an argument.

## Do NOT
- Change what gets imported or how cue slots are assigned.

## Acceptance
- [x] Items done; tests pass; standard build passes; `git diff` shows RekordboxPdb.kt as text.

## Hardware test (Adrian)
1. Re-import a rekordbox stick: same tracks and playlists, noticeably faster on a big stick.

## Implementation notes (2026-11-30, Opus 5.5)
- Files changed: RekordboxPdb.kt (`'\u0000'`), RekordboxImporter.kt (TreeResolver now one
  `DocumentsContract` children query per directory via `Scanner.listChildren`, NFC-normalised
  name matching; progress throttled to ~10/s, last track always reported), Scanner.kt
  (`listChildren`/`rootName` helpers, both walks use them, document URIs unchanged; no
  `METADATA_KEY_SAMPLERATE`, stored rate kept, upsert skipped when tags/duration/source are
  unchanged), Library.kt `onUpgrade` (escaped LIKE prefix), RekordboxAnlzTest.kt
  (`parseCues_streamedFileMatchesParse`: full, truncated x2, non-ANLZ, zero-length section),
  pdbcheck.py (PCP2 comment at +40/+44; export.pdb path is argv[1], ANLZ looked up beside it).
- Build: BUILD SUCCESSFUL; tools/test.ps1 62 run, 0 failed. pdbcheck on the RekordboxWriterTest
  fixture decodes the PCP2 comments ('Drop', 'Outro ✓').
- Deviations from the ticket: none. RekordboxPdb.kt is now stored as text, so this one commit
  also normalises its line endings (CRLF to LF per `.gitattributes`), a whole-file diff.
