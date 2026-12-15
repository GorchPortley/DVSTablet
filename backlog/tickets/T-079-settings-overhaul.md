# T-079: Settings overhaul - sections, plain words, advanced hidden

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | opus | low | tab | T-076 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt` (may be split into
`ui/settings/*.kt`), `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring only),
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (UI state only), `data/Settings.kt`.

## Why (Adrian, 2026-12-14)
"... including the settings views." Setup is one long sheet: NI interface, Android audio, control
record, output mode, channel routing, controller, cue zones, library backup + auto backup,
recording, Pioneer mixer, USB probe, diagnostics.

## What to change (every setting kept)
1. A settings screen with a **section list on the left** and the section on the right:
   - **Audio device** (NI interface, Android audio, Pioneer mixer, sample rate)
   - **Decks & timecode** (control record, cue zones, MT quality, quantize default)
   - **Outputs & routing** (output mode DVS / internal mixer, channel routing)
   - **Controller**
   - **Library & backup** (backup/export/import, auto backup folder)
   - **Recording** (T-075 source and folder)
   - **Appearance** (T-076 theme)
   - **Advanced** (diagnostics, capture, USB probe report, buffer/period options) - collapsed by
     default with a one-line "for troubleshooting" note.
2. Each row: plain-language label, one-line explanation in TextDim, the control on the right.
   Toggles look like toggles, choices like segmented controls, actions like buttons.
3. The device status (connected device, rate, errors) at the top of Audio device.
4. T-076 roles only; 4/8 dp grid; >= 44 dp rows.

## Do NOT
- Change what any setting does or its saved key. Drop any setting.

## Acceptance
- [ ] Every setting from before is present (list old -> new section in the ticket notes).
- [ ] Advanced is collapsed by default. Both themes. Standard build passes.

## Hardware test (Adrian)
1. Open Setup: connect the Audio 8, change routing, set the auto backup folder and the theme, without scrolling through diagnostics.
