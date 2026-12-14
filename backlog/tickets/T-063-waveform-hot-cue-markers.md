# T-063: Hot cues are not shown on the waveforms

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | S | opus | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/Visuals.kt`.

## Why (Adrian, 2026-12-14)
"The waveform view does not show the hotcues correctly, there is only a green dot at the top of
the playhead that doesn't move."

## Cause
`ScrollingWaveform`'s cue loop named its lambda parameter `pos`, shadowing the playhead position,
so every cue was drawn at `timeToX(pos, pos, ...)` = the centre. The overview drew no cues at all.

## Change
- Scrolling waveform: cue line + numbered flag (1-8) at the cue's real time, one colour per slot (`cueColor(i)`).
- Overview: a tick per hot cue over the whole track, same colours.

## Hardware test (Adrian)
1. Load a track with hot cues and play it: numbered coloured flags scroll past with the music and sit on the cue points.
2. The overview strip shows a coloured tick for every hot cue.
