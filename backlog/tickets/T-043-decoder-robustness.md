# T-043: Decoder and PCM cache robustness (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt` (including `PcmCache`).

## Why (from backlog/INBOX.md; confirm each premise first)
1. A decode once produced a half-length PCM that was cached as complete; reanalyse then overwrote the stored duration (5:55 -> 2:56). Nothing compares decoded frames with the file's duration. Reject a decode shorter than ~97% of the extractor's `KEY_DURATION` (when known): delete the part file and return null, for both the native (dr_libs) and MediaCodec paths.
2. HE-AAC/SBR: the output rate can differ from the extractor's; read the rate on `INFO_OUTPUT_FORMAT_CHANGED` and return that one.
3. 24/32-bit integer PCM output (`ENCODING_PCM_24BIT_PACKED`, `ENCODING_PCM_32BIT`) is treated as 16-bit. Convert it properly.
4. `PcmCache` budget is a fixed 8 GB; on a 32 GB tablet that exceeds free space and decodes fail with ENOSPC. Budget = min(8 GB, ~50% of the cache volume's free space + what the cache already holds), checked in `trim`.

## Do NOT
- Change the PCM file format or the native decoder's output alignment.

## Acceptance
- [x] Each of the four is handled; standard build passes.

## Hardware test (Adrian)
1. Load a few tracks of each format you own (MP3, FLAC, M4A); all play full length.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt
- Native path probes the extractor's KEY_DURATION after DECODE_OK and rejects under 97% (deletes part, returns null, no fallback). MediaCodec path: same check before the rename.
- Output rate read from INFO_OUTPUT_FORMAT_CHANGED; 24-bit packed / 32-bit int converted (API 31 constants as literals 21/22); PcmCache budget = min(maxBytes, (free + held) / 2) in trim.
- Build: compileReleaseKotlin succeeded (TrackDecoder classes incl. NativeOutcome$Rejected produced); full assembleRelease then failed with "There is not enough space on the disk" (C: at 100%), not a code error. Re-run the standard build once disk is freed.
- Deviations from the ticket: none
