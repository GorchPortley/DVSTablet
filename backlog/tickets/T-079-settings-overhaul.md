# T-079: Settings overhaul - sections, plain words, advanced hidden

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | opus | low | tab | T-076 |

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
- [x] Every setting from before is present (list old -> new section in the ticket notes).
- [ ] Advanced is collapsed by default. Both themes. Standard build passes.

## Hardware test (Adrian)
1. Open Setup: connect the Audio 8, change routing, set the auto backup folder and the theme, without scrolling through diagnostics.

## Design notes (2026-12-14, Opus 5.5) - written before coding
Full-screen-ish dialog (92% x 90%, max 1200 dp wide): header (Settings, Refresh, Close), a section
list on the left (232 dp, 48 dp rows, Audio device shows its connection state), the chosen section
on the right (scrolls on its own, content max 840 dp). Rows: label + one TextDim line on the left,
control on the right; toggles are Switches, choices are segmented controls, actions are buttons.
Palette roles only; 4/8 dp grid; rows >= 48 dp. Advanced opens collapsed every time the sheet
opens, behind a "for troubleshooting" note and a Show button.

Sections and old -> new placement (every setting kept, same keys and VM calls):
| Old place | Setting | New section |
|---|---|---|
| status card (top) | connected device, rate, channels, error + DISCONNECT | Audio device (top) |
| NATIVE INSTRUMENTS INTERFACE | NI device list | Audio device |
| PIONEER DJ MIXER | DJM list, "Decks on LINE inputs", routing note, RESCAN USB | Audio device |
| ANDROID AUDIO | output list, input list | Audio device |
| DIAGNOSTICS | Sample rate | Audio device |
| CONTROL RECORD | timecode format | Decks & timecode |
| CONTROL RECORD | Phono-level input | Decks & timecode |
| DIAGNOSTICS | Input trim (timecode), per deck | Decks & timecode |
| CUE ZONES (REL) | cue zones on/off | Decks & timecode |
| long-press on MT pill only | MT quality High/Light (same toggleKeyLockQuality) | Decks & timecode (new row; long-press stays) |
| Q button only | Quantize (enableQuantize, saved) | Decks & timecode (new row) |
| OUTPUT MODE | DVS / internal mixer | Outputs & routing |
| CHANNEL ROUTING | per-deck input pair, output pair, SWAP L/R + help | Outputs & routing |
| DIAGNOSTICS | Preview output (PFL) | Outputs & routing |
| CONTROLLER | ControllerSection (unchanged inside) | Controller |
| LIBRARY BACKUP | Export, Export CSV, Import, status | Library & backup |
| LIBRARY BACKUP | Auto backup folder + last time | Library & backup |
| RECORDING (RecordingSection in RecordBar.kt) | source pair, folder, status | Recording (rows rebuilt here on the same VM calls) |
| APPEARANCE | Warm dark / Light / Follow system | Appearance |
| DIAGNOSTICS | Test tone, Data alignment, Output byte phase, Output queue depth, Buffer size, Engine period, Loopback capture, Ramp test, diagnostics text | Advanced |
| USB PROBE REPORT | probe list, status, rescan | Advanced |

## Implementation notes (2026-12-14, Opus 5.5)
- Files changed: `ui/SetupSheet.kt` (shell: header, section list, page host; parameter list unchanged),
  new `ui/settings/SettingsWidgets.kt` (row, block, toggle, segmented, button, device choice) and
  `ui/settings/SettingsPages.kt` (one composable per section). MainActivity, DjViewModel, Settings untouched.
- Build: BUILD SUCCESSFUL; tools/test.ps1 77 run, 0 failed.
- Deviations from the ticket: Recording rows are rebuilt in SettingsPages.kt on the same VM calls,
  because `RecordingSection()` lives in RecordBar.kt (T-078's file); it is now unused (INBOX).
  Input trim moved to Decks & timecode and Preview output (PFL) to Outputs & routing rather than
  Advanced: both are everyday settings. Acceptance "Advanced collapsed / both themes" needs the tablet.
