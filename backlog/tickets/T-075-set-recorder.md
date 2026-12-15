# T-075: Set recorder

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | opus | medium | yes | — |

**Files you may touch:** new `app/src/main/cpp/recorder.{h,cpp}`, `app/src/main/cpp/engine.{h,cpp}` (a tap
only), `app/src/main/cpp/CMakeLists.txt`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt` (grep first,
rule 7), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, a new `app/src/main/java/com/turntablet/dvs/ui/RecordBar.kt`
(or the top bar in `MainActivity.kt`), `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt`, `README.md`.

## Why (Adrian, 2026-12-14)
"Add a set recorder. Use a pair of inputs as the source (if it's not too taxing on the system) if
using an external mixer, and if there's a master for the internal mixer, record that."

## What to change
1. **Source** (Setup -> RECORDING):
   - DVS / external mixer mode: one **input pair** of the interface, picked from the pairs not
     used as a deck's timecode input (e.g. Audio 8 inputs C or D fed from the mixer's REC/booth
     out). If every pair is a deck input, say so and disable recording.
   - Internal mixer mode (T-041): the **master** bus, post-fader, exactly what goes to pair 0.
     Auto-selected when the internal mixer is on.
2. **Capture on the real-time path, write off it** (CLAUDE.md rule 1): the engine copies the chosen
   frames (input pair or master) into a preallocated lock-free SPSC ring (several seconds,
   allocated when recording is armed, never in the callback), nothing else. A writer thread drains
   it to disk. If the writer falls behind and the ring fills, drop and count the lost frames
   (never block the audio thread); show the count. Reuse what `writeCapture` already does where
   it fits, but this is streaming, not a fixed buffer.
3. **File:** WAV, 48 kHz (the device rate), stereo, 24-bit (or 32-bit float), written to a folder
   the user picks once (SAF tree, persisted; default suggestion Music/TurnTablet), named
   `TurnTablet-set-YYYY-MM-DD-HHMM.wav`. Write the header with a placeholder and patch the sizes
   on stop; also patch them every ~10 s so a crash or power loss leaves a playable file. Split at
   the 4 GB WAV limit into `-part2` etc.
4. **UI:** a REC button in the top bar (red, blinking while recording) with elapsed time, a small
   level meter of the recorded signal, and free space left. Stop asks no question; a long-press
   is not needed. Recording carries on across Setup, library and sort screens. Show a warning
   when free space drops below 10 minutes.
5. **Cost:** report the extra CPU on the audio thread (should be a memcpy per block) and the
   write rate (48 kHz x 2 ch x 3 B = 288 kB/s). Test with the release build that recording does
   not change the caiaq starvation counters (no measurement on the tablet is possible for you;
   estimate and say so).
6. Record **off** by default and nothing is captured until armed; with recording off the audio path
   is exactly as now.

## Do NOT
- Allocate, lock, log, do I/O or JNI on the USB thread / AAudio callback. Touch caiaq output scheduling (rule 5).
- Encode on the fly (MP3/AAC) - WAV only; encoding can be a later ticket.

## Acceptance
- [ ] External mixer: record 2 minutes from an input pair fed by the mixer; the WAV plays back cleanly.
- [ ] Internal mixer: record the master; crossfader moves are in the file.
- [ ] Pull power mid-recording: the file is still playable up to the last ~10 s.
- [ ] Recording on vs off: no new crackles on the decks (compare starvation counters).
- [x] Standard build passes.

## Hardware test (Adrian)
1. Patch the mixer's REC/booth out into Audio 8 input C. Setup -> RECORDING: source = pair C, pick a folder. Press REC, mix for 5 minutes, stop.
2. The WAV in the folder plays back the whole mix with no gaps or clicks, and the decks did not crackle while recording.

## Implementation notes (2026-12-14, opus)
- Files changed: new `cpp/recorder.{h,cpp}` (SPSC ring, WAV helpers, writer thread), `engine.{h,cpp}`
  (Recorder member + one `tap()` at the end of `process()`), `CMakeLists.txt` (appended
  `target_sources`), `jni_bridge.cpp` + `NativeEngine.kt` (appended `nativeRecord*` block),
  `Settings.kt` (`REC_FOLDER`, `REC_PAIR`), `DjViewModel.kt` (recorder section), new `ui/RecordBar.kt`
  (`RecordBar` + `RecordingSection`), one-line calls in `MainActivity.kt` (top bar) and
  `ui/SetupSheet.kt`, `README.md`; new host test `app/src/test/cpp/recorder_test.cpp`
  (`g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/recorder_test.cpp -o build/recorder_test && build/recorder_test`, passes).
- Design: Kotlin creates the WAV via SAF (`DocumentFile.createFile`, "rw"), passes `detachFd()`;
  native owns the fd, `write()`s 24-bit PCM, `pwrite()`s the header + `fdatasync` every 10 s and on
  stop; `wantNext` a minute before the 4 GB limit, Kotlin supplies `-partN` fd. Free space via `fstatvfs`.
  Ring 2^19 frames (10.9 s @ 48 kHz, 4 MB), allocated on first REC, kept for engine life.
- Cost (estimate, not measured): audio thread one strided copy of 2 x frames floats per block
  (~1-2 us / 192 frames); write rate 288 kB/s at 48 kHz.
- Build: BUILD SUCCESSFUL; tools/test.ps1 77/0 failed; host tests recorder + slip pass.
- Deviations from the ticket: `MainActivity.kt` gets one line (the RecordBar call) and `SetupSheet.kt`
  one line; the input source is recorded raw (no deck swap/trim). Source is fixed for a recording.
