# T-076: Warm-black dark theme and a light theme

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | opus | medium | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/Theme.kt` and every `ui/*.kt` +
`MainActivity.kt` for colour references only, `app/src/main/java/com/turntablet/dvs/data/Settings.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (theme setting only), `app/src/main/res/values*/` (window
background / status bar), `README.md`.

## Why (Adrian, 2026-12-14)
"Go with a warm black dark mode instead of the blue black dark mode it currently is (as well as an
additional light mode)."

## What to change
1. **Themeable palette.** `Palette` is an `object` with fixed colours used ~500 times. Turn it into a
   set of named roles backed by the current theme (e.g. `object Palette { var theme by
   mutableStateOf(WarmDark); val Background get() = theme.background ... }`, or a
   CompositionLocal) so existing call sites keep compiling and recompose on a theme change.
   Remove the hard-coded `Color(0x...)` in LibraryPane, SortScreen, Visuals (route them through
   roles); waveform band colours and the 8 hot-cue colours may stay fixed across themes but must
   read well on both backgrounds (adjust if not).
2. **Warm black (new default).** No blue cast anywhere. Starting point (tune for contrast, check
   WCAG AA for text): Background #12100E, Panel #1B1815, PanelHigh #25211D, Border #3A332C,
   Text #F3EDE6, TextDim #A69C90, Accent kept green #3DDC84 unless a warm accent reads better
   (propose, e.g. amber #F2A541, and keep deck colours distinguishable from it), Warn #FFB020,
   Danger #FF5B5B.
3. **Light theme.** Warm off-white, not pure white: Background #F6F3EE, Panel #FFFFFF,
   PanelHigh #EDE8E1, Border #D6CEC3, Text #1E1A16, TextDim #6B6259, darker accent/deck colours
   for contrast on light. Waveforms, scopes, the overview bitmap cache (it must re-render on a
   theme change) and the timecode scope must be legible.
4. **Setting:** Appearance = Warm dark (default) / Light / Follow system, saved in Settings; it
   applies immediately without a restart. Also the Material `colorScheme`, the window background
   and the system bars (keep immersive mode).
5. No layout changes in this ticket (T-077/078/079 do those).

## Acceptance
- [ ] Every screen (mix, library, sort, Setup, Plex, mixer, record bar) in both themes: no blue-black left, all text readable.
- [ ] Switching theme is instant and survives a restart.
- [x] Standard build passes.

## Hardware test (Adrian)
1. The app opens in warm black. Setup -> Appearance -> Light: everything turns light at once, waveforms still readable. Back to warm dark.

## Implementation notes (2026-12-14, Opus 5.5)
- Files changed: `ui/Theme.kt` (ThemeColors class, WarmDark/WarmLight, theme-backed `Palette`,
  `TurnTabletTheme(appearance)` sets Material scheme, window background, bar colours + light-bar
  flags), `data/Settings.kt` (APPEARANCE), `DjViewModel.kt` (`appearance` + `chooseAppearance`),
  `MainActivity.kt`, `ui/SetupSheet.kt` (Appearance section), `ui/Visuals.kt`, `ui/LibraryPane.kt`,
  `ui/SortScreen.kt`, `ui/DeckPanel.kt`, `ui/MixerPanel.kt`, `ui/RecordBar.kt` (colour refs only),
  `res/values/themes.xml`, `README.md`.
- Roles: Background, Panel (=Surface), PanelHigh (=SurfaceVariant), Border, Divider, Text, TextDim,
  Accent, OnAccent, Warn, Danger, Selection, Played, Playhead, PlayheadHalo, MeterOk/Hot/Clip,
  DeckColors, BandLow/Mid/High, CueColors, CrateColors. Existing names unchanged.
- Accent stays green: amber would collide with deck 1 (orange) and Warn.
- Contrast (WCAG, on Background / Panel / PanelHigh):
  - Warm dark: Text 16.3/15.2/13.8, TextDim 7.0/6.6/5.9, Accent 10.6/9.9/9.0, Warn 10.4/9.7/8.7,
    Danger 6.6/6.1/5.5, decks >= 4.9 on PanelHigh; on Selection: Text 12.4, TextDim 5.3.
  - Light: Text 15.6/17.3/14.2, TextDim 6.2/6.9/5.6, Accent 5.6/6.2/5.1, Warn 5.6/6.2/5.1,
    Danger 5.3/5.9/4.8, decks >= 4.6 on PanelHigh; on Selection: Text 14.2, TextDim 5.6, Accent 5.1.
  - OnAccent on deck/accent fills >= 5.6 in both. Waveform bands >= 3.9:1, cue colours >= 3.6:1 on
    PanelHigh (graphics, 3:1 target). Dark cue 7/8 lightened (#B34DD0, #E0306E) to clear 3:1.
- Overview bitmap cache reads `Palette.theme` in the cache scope, so it re-renders on a theme change.
- Build: BUILD SUCCESSFUL; tests 77 run, 0 failed.
- Deviations from the ticket: band, cue and crate colours are per-theme (light variants darkened)
  rather than fixed, because the dark-theme yellows/whites are unreadable on off-white.
