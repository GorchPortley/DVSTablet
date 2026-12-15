# TurnTablet backlog

Rows are in **recommended execution order** — `/do-ticket next` takes the first
`TODO` row whose dependencies are `DONE`/`VERIFIED` (skipping hardware rows
unless told otherwise). Agents update the Status column; Adrian sets
`VERIFIED` after a hardware test passes, or puts it back to `TODO` with a note
in the ticket if it fails.

Statuses: `TODO` · `IN PROGRESS` · `DONE` (built, no hardware needed) ·
`NEEDS-HW-TEST` (built, Adrian must try it) · `VERIFIED` · `BLOCKED` (see note in ticket)

HW column: **yes** = needs the Audio 8 + decks · **tab** = needs the tablet only · **no** = build + static checks are enough.

## Wave 0 — set up the safety net (no app behaviour changes)
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 1 | [W-01](tickets/W-01-put-project-under-git.md) | Put the project under git | P0 | XS | haiku | no | — | DONE |
| 2 | [W-02](tickets/W-02-build-script-and-gradle-wrapper.md) | One-command build script + Gradle wrapper | P0 | S | haiku | no | W-01 | DONE |
| 3 | [T-027](tickets/T-027-back-up-signing-key.md) | Back up the signing key | P2 | XS | haiku | no | — | DONE |

## Wave 1 — crashes and data loss
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 4 | [T-005](tickets/T-005-rescan-wipes-musical-key.md) | Re-scanning a folder erases imported musical keys | P0 | XS | haiku | no | W-01 | DONE |
| 5 | [T-003](tickets/T-003-atomic-pcm-decode.md) | Half-decoded track can be loaded/analysed as complete | P0 | S | sonnet | no | W-01 | DONE |
| 6 | [T-001](tickets/T-001-serialize-audio-device-lifecycle.md) | Serialize audio-device start/stop across threads | P0 | M | sonnet | yes | W-01 | NEEDS-HW-TEST |
| 7 | [T-004](tickets/T-004-serialize-track-loads-per-deck.md) | Two loads onto one deck can race | P0 | S | sonnet | no | T-001 | DONE |
| 8 | [T-002](tickets/T-002-timecode-format-change-race.md) | Timecode format/phono change while streaming can crash | P0 | M | sonnet | yes | T-001 | NEEDS-HW-TEST |

**Checkpoint A →** `/ship`, then run the hardware tests for T-001 and T-002 (listed in `SHIPPED.md`).

## Wave 2 — the things you notice while DJing
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 9 | [T-007](tickets/T-007-stale-gesture-callbacks.md) | Hold-to-clear cue and tap-to-seek use stale callbacks | P1 | XS | sonnet | no | W-01 | DONE |
| 10 | [T-006](tickets/T-006-regenerate-missing-waveforms.md) | rekordbox tracks never get a waveform; evicted tracks lose theirs | P1 | S | sonnet | no | T-003 | DONE |
| 11 | [T-008](tickets/T-008-bpm-fractional-lag.md) | Detected BPM snaps to a coarse lattice | P1 | M | sonnet | tab | W-01 | NEEDS-HW-TEST |
| 12 | [T-014](tickets/T-014-rescan-skip-pioneer-and-hidden-dirs.md) | Library rescan walks rekordbox's ANLZ folders | P1 | XS | haiku | no | W-01 | DONE |
| 13 | [T-010](tickets/T-010-rekordbox-album-id-offset.md) | rekordbox album id read from the wrong offset | P1 | XS | haiku | no | W-01 | DONE |
| 14 | [T-011](tickets/T-011-rekordbox-import-transactions.md) | Speed up rekordbox import (transactions, playlist order) | P1 | M | sonnet | no | T-005 | DONE |
| 15 | [T-015](tickets/T-015-album-art-jank-and-memory.md) | Album art jank, full-size decodes, lost art | P1 | M | sonnet | no | W-01 | DONE |
| 16 | [T-016](tickets/T-016-persist-settings.md) | Persist settings, library/page state; auto-connect | P1 | M | sonnet | tab | — | NEEDS-HW-TEST |
| 17 | [T-017](tickets/T-017-usb-attach-detach-handling.md) | Unplug/replug handling for the Audio 8 | P1 | M | sonnet | yes | T-016 | NEEDS-HW-TEST |

**Checkpoint B →** `/ship`, run the hardware tests, re-analyse a few known-BPM tracks (T-008), re-import the rekordbox stick (T-010/T-011).

## Wave 3 — tooling that makes later sessions cheaper
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 18 | [W-04](tickets/W-04-tablet-helper-tool.md) | `tools/tt.py` tablet helper | P1 | M | sonnet | no | W-01 | DONE |
| 19 | [W-05](tickets/W-05-adopt-recovered-measurement-tools.md) | Move recovered measurement tools into `tools/measure/` | P2 | S | haiku | no | W-01 | DONE |
| 20 | [W-06](tickets/W-06-jvm-unit-tests.md) | JVM unit tests for the parsers | P2 | M | sonnet | no | W-02 | DONE |
| 21 | [W-03](tickets/W-03-ship-script.md) | `tools/ship.ps1` | P2 | S | sonnet | no | W-02 | DONE |
| 22 | [T-031](tickets/T-031-readme-output-section-stale.md) | README describes an output scheme the code no longer uses | P2 | XS | sonnet | no | W-01 | DONE |

## Wave 4 — robustness and polish
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 23 | [T-024](tickets/T-024-cue-db-writes-off-main.md) | Cue DB writes off the main thread | P2 | XS | haiku | no | W-01 | DONE |
| 24 | [T-026](tickets/T-026-coroutine-robustness.md) | Background jobs: error handling and re-entry guards | P2 | S | sonnet | no | T-003 | DONE |
| 25 | [T-021](tickets/T-021-library-search-debounce.md) | Library search shows stale results | P2 | S | sonnet | no | W-01 | DONE |
| 26 | [T-022](tickets/T-022-grid-nudge-race.md) | Rapid grid nudges lost / out of order | P2 | S | sonnet | no | W-01 | DONE |
| 27 | [T-023](tickets/T-023-tap-tempo-per-deck.md) | Tap tempo state shared between decks | P2 | S | sonnet | no | W-01 | DONE |
| 28 | [T-018](tickets/T-018-reset-engine-on-viewmodel-clear.md) | Old tracks stay live after back-out and reopen | P2 | XS | haiku | no | T-004 | DONE |
| 29 | [T-012](tickets/T-012-rekordbox-anlz-streaming-read.md) | Stop reading whole .EXT files / export.pdb twice | P2 | M | sonnet | no | T-011 | DONE |
| 30 | [T-013](tickets/T-013-rekordbox-import-error-reporting.md) | rekordbox import hides the real error | P2 | S | sonnet | no | T-012 | DONE |
| 31 | [T-009](tickets/T-009-first-beat-fold-to-bar.md) | Analyser folds the "1" into a beat, not a bar | P2 | S | sonnet | tab | T-008 | NEEDS-HW-TEST |
| 32 | [T-019](tickets/T-019-reduce-30hz-recomposition.md) | Whole screen recomposes 30x/s | P2 | M | sonnet | tab | T-007 | NEEDS-HW-TEST |
| 33 | [T-020](tickets/T-020-waveform-drawing-cost.md) | Overview redrawn per frame; scrolling waveform shimmers | P2 | M | sonnet | tab | T-019 | NEEDS-HW-TEST |
| 34 | [T-025](tickets/T-025-caiaq-hot-path-cpu.md) | Two avoidable CPU costs on the USB audio thread | P2 | S | sonnet | yes | W-01 | NEEDS-HW-TEST |

**Checkpoint C →** `/ship` and test.

## Wave 5 — low priority
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 35 | [T-033](tickets/T-033-remove-unused-dependencies.md) | Remove unused heavy dependencies | P3 | XS | haiku | no | W-02 | DONE |
| 36 | [T-035](tickets/T-035-library-indices-and-delete-source.md) | DB indices; deleteSource deletes while iterating | P3 | S | sonnet | no | T-011 | DONE |
| 37 | [T-032](tickets/T-032-no-signal-stuck-after-runout.md) | "Not locked" stuck after the run-out | P3 | XS | haiku | yes | W-01 | NEEDS-HW-TEST |
| 38 | [T-028](tickets/T-028-capture-buffer-race.md) | Diagnostic capture can write into freed memory | P3 | S | sonnet | yes | T-001 | NEEDS-HW-TEST |
| 39 | [T-029](tickets/T-029-aaudio-robustness.md) | Android-audio path: disconnect detection, callback allocation | P3 | S | sonnet | no | T-017 | DONE |
| 40 | [T-030](tickets/T-030-request-record-audio-permission.md) | Request RECORD_AUDIO for Android-audio input | P3 | S | haiku | no | W-01 | DONE |
| 41 | [T-034](tickets/T-034-native-release-optimisation-flags.md) | Release native code builds at -O2, not -O3 | P3 | S | sonnet | yes | W-02 | NEEDS-HW-TEST |
| 42 | [W-07](tickets/W-07-debug-adb-command-channel.md) | Debug-only adb command channel | P3 | M | sonnet | no | W-04 | DONE |
| 43 | [W-08](tickets/W-08-local-reference-sources.md) | Keep reference sources locally | P3 | S | haiku | no | W-01 | DONE |

## Wave 6 — features
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 44 | [T-036](tickets/T-036-rekordbox-usb-export.md) | Write a rekordbox-compatible USB stick from the tablet | P2 | L | opus | yes | — | NEEDS-HW-TEST |

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 45 | [T-037](tickets/T-037-alphabet-jump-bar.md) | A-Z jump bar for long lists | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 46 | [T-038](tickets/T-038-waveform-drag.md) | Drag the waveforms to move through the track | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 47 | [T-039](tickets/T-039-midi-controllers.md) | Pioneer DDJ / USB MIDI controllers drive the decks | P2 | L | sonnet | yes | T-016 | NEEDS-HW-TEST |
| 48 | [T-040](tickets/T-040-pioneer-djm-driver.md) | Pioneer DJM mixers as the audio interface (750MK2 first) | P2 | XL | opus | yes | — | NEEDS-HW-TEST |

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 49 | [T-041](tickets/T-041-controller-mixer.md) | Internal mixer for controller-only setups | P2 | L | opus | yes | — | NEEDS-HW-TEST |

## Wave 7 — Adrian's requests (2026-11-29) and the inbox sweep
| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 50 | [T-047](tickets/T-047-library-offline-and-multiselect.md) | Library: offline-only view, single-track offline, multi-select to crates | P1 | M | sonnet | tab | — | NEEDS-HW-TEST |
| 51 | [T-048](tickets/T-048-waveform-flicker.md) | Waveforms pulse light and dark; smoother playhead | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 52 | [T-049](tickets/T-049-deck-fine-pitch-and-manual-loops.md) | Per-deck ±0.1% speed and manual loop IN/OUT | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 53 | [T-042](tickets/T-042-analysis-fixes.md) | Analyser: silence, short tracks, DnB octave, speed | P2 | M | sonnet | tab | — | NEEDS-HW-TEST |
| 54 | [T-043](tickets/T-043-decoder-robustness.md) | Decoder and PCM cache robustness | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 55 | [T-044](tickets/T-044-engine-safety-fixes.md) | Engine, player and driver safety fixes | P2 | M | opus | yes | — | NEEDS-HW-TEST |
| 56 | [T-045](tickets/T-045-library-import-fixes.md) | Library and rekordbox import fixes | P2 | M | sonnet | tab | — | NEEDS-HW-TEST |
| 57 | [T-050](tickets/T-050-pioneer-followups.md) | Pioneer DJM: replug reconnect, live routing, DJM-850 | P2 | S | sonnet | yes | — | NEEDS-HW-TEST |
| 59 | [T-051](tickets/T-051-cold-start-usb-crash.md) | Crash on open with the Audio 8 already plugged in | P0 | S | opus | yes | — | NEEDS-HW-TEST |
| 60 | [T-052](tickets/T-052-instant-doubles.md) | Instant doubles | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 58 | [T-046](tickets/T-046-ui-and-build-polish.md) | UI and build polish | P3 | M | sonnet | tab | T-047 | NEEDS-HW-TEST |

## Wave 7 — sorting a big library into crates (USB-export compatible)
Crate names use " / " as the folder separator (`DS / Spy`, `JG / Darkside`): the rekordbox import already flattens folders that way, and T-059 exports them back as folders. Energy 1-5 = rekordbox star rating; tags = rekordbox COMMENTS.

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 61 | [T-053](tickets/T-053-tags-energy-and-word-search.md) | Tags and energy on tracks; search matches every word | P1 | M | sonnet | tab | — | NEEDS-HW-TEST |
| 62 | [T-054](tickets/T-054-library-backup-and-restore.md) | Back up and restore crates, tags, energy, cues and grids | P1 | M | sonnet | tab | T-053 | NEEDS-HW-TEST |
| 63 | [T-055](tickets/T-055-unsorted-view.md) | "Unsorted" view - tracks in no crate yet | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 64 | [T-056](tickets/T-056-file-everything-in-view.md) | Select everything in view; file into a crate or keep offline, with undo | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 65 | [T-057](tickets/T-057-crate-rename-colour-move.md) | Rename and colour crates; move a track between crates | P2 | S | sonnet | tab | T-053 | NEEDS-HW-TEST |
| 66 | [T-058](tickets/T-058-sort-mode.md) | Sort mode - audition a queue and file with big buttons | P1 | L | sonnet | yes | T-053, T-055 | NEEDS-HW-TEST |
| 67 | [T-059](tickets/T-059-usb-export-many-crates-tags-rating-colour.md) | USB export: many crates as folders, tags/energy/colour, re-export | P1 | M | sonnet | yes | T-053, T-057 | NEEDS-HW-TEST |
| 68 | [T-060](tickets/T-060-rekordbox-import-tags-rating-colour.md) | rekordbox import reads comments, rating, label | P2 | S | sonnet | tab | T-053, T-059 | NEEDS-HW-TEST |
| 69 | [T-061](tickets/T-061-controller-sort-mode.md) | Drive sort mode from the controller | P2 | M | sonnet | yes | T-058 | NEEDS-HW-TEST |
| 70 | [T-062](tickets/T-062-crate-folders-and-smart-crates.md) | Crate folders in the strip; smart crates | P3 | M | sonnet | tab | T-053 | NEEDS-HW-TEST |

**Checkpoint C →** `/ship` after T-058, sort for an evening; `/ship` again after T-059 and test a stick on a CDJ.

## Wave 8 — Adrian 2026-12-14

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 71 | [T-063](tickets/T-063-waveform-hot-cue-markers.md) | Hot cues not shown on the waveforms | P0 | S | opus | tab | — | NEEDS-HW-TEST |
| 72 | [T-064](tickets/T-064-library-hot-cue-indicator.md) | See which tracks have hot cues in the library | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 73 | [T-065](tickets/T-065-two-step-bar-grid.md) | Two-step grid: tap 1.1 then 2.1 | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 74 | [T-066](tickets/T-066-sort-starts-at-selection.md) | Sort starts at the selected track | P1 | S | opus | tab | — | NEEDS-HW-TEST |
| 75 | [T-067](tickets/T-067-dvs-record-cue-zones.md) | Needle-drop cue zones on the control record (REL) | P1 | M | opus | yes | — | NEEDS-HW-TEST |
| 76 | [T-068](tickets/T-068-automatic-library-backup.md) | Automatic library backup | P1 | S | sonnet | tab | T-054 | NEEDS-HW-TEST |
| 77 | [T-069](tickets/T-069-played-history.md) | Played history and played markers | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 78 | [T-070](tickets/T-070-caiaq-stop-terminate.md) | App aborts when the Audio 8 stream stops after a USB error | P0 | S | opus | yes | — | NEEDS-HW-TEST |
| 79 | [T-071](tickets/T-071-harmonic-key-matching.md) | Harmonic key matching in the library | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 80 | [T-072](tickets/T-072-hot-cue-quantize.md) | Quantize for hot cues and loops | P2 | M | opus | yes | — | NEEDS-HW-TEST |
| 81 | [T-073](tickets/T-073-slip-mode.md) | Slip mode | P2 | M | opus | yes | T-067 | NEEDS-HW-TEST |
| 82 | [T-074](tickets/T-074-master-tempo-key-lock.md) | Master tempo (key lock) | P1 | L | opus | yes | — | NEEDS-HW-TEST |
| 83 | [T-075](tickets/T-075-set-recorder.md) | Set recorder (input pair or internal master) | P1 | M | opus | yes | — | NEEDS-HW-TEST |

## Wave 9 — UI overhaul (Adrian 2026-12-14)

| # | ID | Title | P | Size | Model | HW | Depends on | Status |
|---|---|---|---|---|---|---|---|---|
| 84 | [T-076](tickets/T-076-warm-black-and-light-themes.md) | Warm-black dark theme and a light theme | P1 | M | opus | tab | — | NEEDS-HW-TEST |
| 85 | [T-077](tickets/T-077-library-overhaul.md) | Library overhaul | P1 | L | opus | tab | T-076 | NEEDS-HW-TEST |
| 86 | [T-078](tickets/T-078-mix-view-overhaul.md) | Mix view overhaul | P1 | L | opus | yes | T-076 | NEEDS-HW-TEST |
| 87 | [T-079](tickets/T-079-settings-overhaul.md) | Settings overhaul | P1 | M | opus | tab | T-076 | NEEDS-HW-TEST |
| 88 | [T-080](tickets/T-080-out-of-memory-crash.md) | App crashes with OutOfMemoryError after running a while | P0 | M | opus | tab | — | NEEDS-HW-TEST |
| 89 | [T-081](tickets/T-081-device-library-plus.md) | Device Library Plus (exportLibrary.db): export and import | P2 | L | opus | yes | — | TODO |
| 90 | [T-082](tickets/T-082-memory-cues-and-saved-loops.md) | Memory cues and saved loops (import, show, jump, export) | P2 | M | opus | yes | T-083 | NEEDS-HW-TEST |
| 91 | [T-083](tickets/T-083-stacked-mix-layout.md) | Stacked mix layout with tabbed deck controls (DVS modes) | P1 | M | opus | tab | T-078 | NEEDS-HW-TEST |
| 92 | [T-084](tickets/T-084-mix-view-finish.md) | Mix view finish: tab spacing, eject, record clip | P1 | S | sonnet | tab | T-083 | NEEDS-HW-TEST |
| 93 | [T-085](tickets/T-085-background-memory-leak.md) | Remaining background memory leak (heap dump) | P0 | M | opus | tab | T-080 | NEEDS-HW-TEST |
| 94 | [T-086](tickets/T-086-library-tags-and-crates.md) | Library tag list, all tags in sort, file from a crate | P1 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 95 | [T-087](tickets/T-087-input-attenuation.md) | Input attenuation | P2 | S | sonnet | yes | — | NEEDS-HW-TEST |
| 96 | [T-088](tickets/T-088-plex-album-art.md) | Plex album art | P2 | S | sonnet | tab | — | NEEDS-HW-TEST |
| 97 | [T-089](tickets/T-089-usb-keep-offline.md) | Keep offline for rekordbox-USB tracks | P1 | M | sonnet | tab | T-086 | NEEDS-HW-TEST |

## Not ticketed
- `INBOX.md` — smaller or unconfirmed findings, and anything agents spot in passing.
- Deliberately excluded (README "settled" list): ring size, engine period, queue depth, 96 kHz, ring-level servo, `start_frame` counters, input trim as an SNR fix.
