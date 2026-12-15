# T-087: Input attenuation (turn the timecode input down, not just up)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | yes | — |

**Files you may touch:** the input gain/trim/boost code in `app/src/main/cpp/` (engine/timecode input
path) and its JNI setter, `NativeEngine.kt`, `DjViewModel.kt`, `ui/settings/*.kt`, `data/Settings.kt`.

## Why (Adrian, 2026-12-15)
"Input signal attenuation (we already have gain)." With hot phono preamps or line-level input, the
timecode signal can be too strong.

## What to change
- Find the existing input gain/boost (Setup -> Decks & timecode: "timecode boost" / "input trim").
  Extend its range below 0 dB (e.g. -24 dB .. +24 dB, 1 dB steps), per deck if the gain is per deck.
- Say in the UI row that digital attenuation cannot undo clipping in the interface's converter: if the
  scope shows a flattened (clipped) signal, turn the input down at the source / use LINE vs PHONO.
- Real-time rule 1: the gain is an atomic float read on the audio path; no allocation or locks.
- README "settled" note: input trim is not an SNR fix - this is for level, not noise.

## Acceptance
- [ ] Gain can go negative; the timecode scope shrinks accordingly; 0 dB unchanged.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. A deck whose scope ring is too big: set -6 dB; the ring shrinks and tracking stays solid.
