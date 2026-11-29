# T-043: Decoder and PCM cache robustness (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt` (including `PcmCache`).

## Why (from backlog/INBOX.md; confirm each premise first)
1. A decode once produced a half-length PCM that was cached as complete; reanalyse then overwrote the stored duration (5:55 -> 2:56). Nothing compares decoded frames with the file's duration. Reject a decode shorter than ~97% of the extractor's `KEY_DURATION` (when known): delete the part file and return null, for both the native (dr_libs) and MediaCodec paths.
2. HE-AAC/SBR: the output rate can differ from the extractor's; read the rate on `INFO_OUTPUT_FORMAT_CHANGED` and return that one.
3. 24/32-bit integer PCM output (`ENCODING_PCM_24BIT_PACKED`, `ENCODING_PCM_32BIT`) is treated as 16-bit. Convert it properly.
4. `PcmCache` budget is a fixed 8 GB; on a 32 GB tablet that exceeds free space and decodes fail with ENOSPC. Budget = min(8 GB, ~50% of the cache volume's free space + what the cache already holds), checked in `trim`.

## Do NOT
- Change the PCM file format or the native decoder's output alignment.

## Acceptance
- [ ] Each of the four is handled; standard build passes.

## Hardware test (Adrian)
1. Load a few tracks of each format you own (MP3, FLAC, M4A); all play full length.
