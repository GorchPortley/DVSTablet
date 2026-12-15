# Inbox

Unticketed findings. Agents append one line each: `- [from <ID>] <file:line> <what>`.
Every so often, ask a strong model to "turn the INBOX items worth doing into
tickets using the template in backlog/README.md" — that is the PM step; the
implementation stays with cheap models.

## Swept 2026-11-29
Most items below are now in T-042 (analysis), T-043 (decoder/cache), T-044 (engine/player/caiaq/aaudio),
T-045 (library/import/pdbcheck), T-046 (UI/build), T-048 (playhead judder) and T-050 (Pioneer).
Left here on purpose - **product calls for Adrian** or **hardware measurement first**:
beat JUMP in ABS; guard against LOAD onto a playing deck; SET 1 undo/long-press; rekordbox
re-import overwriting user cues/grids; `c++_static`; `mlock` for the PCM map; pinning the USB thread
to big cores; a caiaq URB watchdog; a second AAudio output for the mixer's cue bus; streaming the
analysis FFT for hour-long mixes; PVBR index in the rekordbox export; caiaq.h comment wording.

## From the 2026-10-04 audit (not verified line-by-line — confirm the premise before ticketing)

**Timecode / analysis**
- `timecode.cpp` zero-crossing tracker: the `v - zero` update may overflow int32 on a clipped/very hot input (trim cranked up) and drift the zero estimate → lock lost while clipping. Compute in double/int64.
- `analysis.cpp`: half-tempo bias for 170-175 BPM (gridScore averages per phase; 85-175 bonus covers both 87 and 174). Score on-beat minus off-beat contrast. Re-check after T-008.
- `analysis.cpp`: silence/beatless tracks report a confident ~187-191 BPM; should report 0.
- `analysis.cpp`: tracks under ~0.7 s return before writing the waveform.
- `analysis.cpp`: whole mono buffer in memory; a 1-hour mix may fail on a 32-bit process. Stream the FFT.
- `analysis.cpp`: `std::abs(complex)` → `hypotf` per bin; `sqrtf(re*re+im*im)` + precomputed twiddles could make analysis 3-4x faster (estimate).

**Engine / player**
- `player.cpp` ABS retarget (xwax formula) can give a huge or negative sync pitch near scratch direction changes — clamp it.
- `player.cpp`: stopped decks and an idle preview still run full cubic interpolation at zero volume every block — memset fast path saves USB-thread CPU.
- `player.cpp`: double→int64 frame-index conversions are library calls on armv7 (`__aeabi_d2lz`); int32 indices would be cheaper.
- `player.cpp`: tiny loop + far seek spins the wrap loop many iterations; seeking past an active loop snaps back into it.
- README says beat JUMP cannot work in ABS because the offset is re-derived each block, but `cueTo` works in ABS through the same offset — JUMP could probably be enabled in ABS. (Product call for Adrian.)
- `track.cpp`: `MAP_POPULATE` does not pin pages; under memory pressure, needle-drop targets can be evicted → major fault on the USB thread. Idea: `mlock` with fallback, plus a `getrusage` major-fault counter on the USB thread to test it. Hardware measurement first.

**caiaq / devices**
- Pin the USB thread to the big (A73) cores — hypothesis, measure first.
- `caiaq.cpp`: periodic `LOGI` every 5 s from the USB thread (logd socket write) — gate behind a debug flag.
- `caiaq.cpp`: `start()` returns true before URBs are submitted; a failed input-URB resubmit deactivates that slot permanently (enough of them → silent stall while "connected"). Watchdog idea. High risk — needs Opus + hardware.
- `caiaq.cpp`: `awaitReply` retries can stretch a timeout to 4x.
- `caiaq.cpp`: `error_` (std::string) written on the USB thread, read from UI (start-failure path only).
- `aaudio_device.cpp`: engine reads `dev->sampleRate()` before `start()` opens the stream; a different negotiated rate would be missed.

**Library / import**
- `Library.kt` `onUpgrade`: `LIKE` with an unescaped prefix (`_` is a wildcard).
- `Scanner.kt`: `METADATA_KEY_SAMPLERATE` is API 31+, so on the tablet (API 30) every file reads 44100 until decoded (harmless extra upsert).
- `TrackDecoder.kt`: HE-AAC/SBR output rate can differ from the extractor's — read the rate on output-format change. 24/32-bit integer PCM is assumed 16-bit.
- PCM cache budget is a fixed 8 GB; on a 32 GB tablet that can exceed free space → decode fails with ENOSPC. Derive from free space.
- rekordbox TreeResolver: N+1 DocumentFile queries per directory; one `DocumentsContract` children query with display names, plus NFC normalisation (Mac-prepared sticks), would be faster and more robust. Same idea for `Scanner`'s walk.
- rekordbox re-import overwrites user-edited cues/grids with the stick's values (design question).
- rekordbox progress callback launches a Main coroutine per track — throttle to ~10/s.

**UI**
- SetupSheet: choosing an Android-audio input resets the output to the first device.
- Source/Crate delete: the "confirm" state never times out — a second tap minutes later deletes.
- LOAD onto a playing deck has no guard (Serato/Traktor lock playing decks) — product call.
- SET 1 sits beside RECUE/TAP with no undo — a mis-tap overwrites the grid mid-set. Long-press or undo?
- Scrolling waveform moves in 33 ms steps on a 60 Hz display (judder); interpolate the playhead with the frame clock.
- `formatTime` uses `String.format` ~800×/s across both decks.

**Build**
- `c++_static` instead of `c++_shared` would shrink the APK by ~2 MB (only one native library).
- Debug APKs built from Android Studio may contain arm64 only (ABI injection) and will not install on the SM-T510.
- No app icon in the manifest.
- [from T-001] DjViewModel.kt `onCleared()` / `UsbAudio.connection` — `connection` is a plain var touched from deviceDispatcher and Main (onCleared); mark it @Volatile or route onCleared through the dispatcher.
- [from T-001] jni_bridge.cpp `nativeSetTimecodeFormat` — now holds g_lifecycle while building the LUT, so Main's diagnostics poll (`nativeAudioDiagnostics`) can block for that long; revisit if the Setup screen hitches on format change.
- [from T-008] analysis.cpp ~250-285 candidate/octave choice: with the accurate fine search the half-time grid beats 1.15x full-time on DnB, so ~174 BPM tracks read ~87 and a 159.8 track reads 106.6 (autocorr 1.5-beat lag, x2 out of range). 9/40 cached tracks flipped from full to half vs the old code. Needs its own octave-selection ticket (design call; Needs hardware: no).
- [from T-008] TrackDecoder.kt decode() / DjViewModel.kt reanalyze(): one decode of Night-Train produced a half-length PCM (31.2 MB vs 62.6 MB) that was cached as complete; reanalyze() then overwrote the stored duration 5:55 -> 2:56. Transient (a re-decode was full). Nothing compares decoded frames with the file's KEY_DURATION; reject/discard a decode shorter than ~97% of it.
- [from T-010 review] RekordboxPdb.kt:88 `trimEnd('<raw NUL byte>')` — a literal 0x00 in the source makes git treat the file as binary (no diffs/blame). Replace with `'\u0000'`.
- [from W-06] RekordboxPdb.kt:88 readString trims trailing NULs (see the raw-NUL note above) but tools/measure/pdbcheck.py (the "faithful port") does rstrip(" "), i.e. trailing spaces. Tests lock the NUL behaviour only; decide whether spaces should be trimmed too.
- [from T-031] app/src/main/cpp/caiaq.h:278-281 comment says the out queue is 'topped up to a target'; code primes outQueueDepth_ URBs then submits one per input completion (no top-up).
- [from T-022] DjViewModel.kt `setTrackBpm` / `reanalyze` still apply the in-memory edit only after a multi-threaded `Dispatchers.IO` DB write, and `setTrackBpm` writes `track.firstBeat` from the UI-held entry; a nudge right after it can be overwritten. Same dbWriter + synchronous `applyTrackEdit` treatment would fix it. Also `refreshLibrary()` browses on multi-threaded IO, so two overlapping refreshes can deliver out of order.

- [from T-012] app/src/test/java/com/turntablet/dvs/data/RekordboxAnlzTest.kt: no coverage for `RekordboxAnlz.parseCues(FileChannel)`; add a test that writes the existing `anlz(...)` fixtures to a temp file and asserts `parseCues` equals `parse(...).cues` (incl. a truncated file and a zero-length section).
- [from T-019] MainActivity.kt LibraryPane args in DjScreen: `vm.previewPosition`/`previewPlaying` are read in DjScreen's body, so the whole screen still recomposes ~30x/s while a library preview plays; same child-composable treatment would fix it.
- [from W-07] app/build.gradle.kts: the debug buildType has no applicationIdSuffix, so a debug APK (same applicationId, same debug signing key as the release) replaces the release install; a `.debug` suffix would let both coexist and make on-device debug testing safe.
- [from T-041] app/src/main/cpp/aaudio_device.cpp: try a second concurrent AAudio output pinned with setDeviceId to the tablet headphone jack for the mixer's cue bus (needs drift correction); untested on SM-T510, needs hardware.
- [from T-040] pioneer_djm.cpp kModels: the DJM-850 (08e4:0163) has a full kernel entry (EP 0x05/0x86, 8/8, rate request 0x86, snd_djm_ctls_850 with LINE/CD-LINE codes swapped) but was not on T-040's list; one table row plus a code-swap flag would add it.
- [from T-040] DjViewModel.setInputPair/setOutputPair: Pioneer mixer routing is sent only at connect, so changing a pair while a DJM is connected needs a reconnect; a native "re-send routing" call on the live PioneerDjmDevice would make it immediate.
- [from T-017] MainActivity.handleUsbAttach: a Pioneer DJM replug does not auto-reconnect (only NI 0x17cc does); would need the supported-model check from SetupSheet/UsbAudio.findPioneerDevices plus a saved "last was Pioneer" setting.
- [from T-036] tools/measure/pdbcheck.py:171 reads the PCP2 comment length at +44 and text at +48; RekordboxAnlz.kt (and rekordcrate) use +40/+44, so pdbcheck shows every comment empty. pdbcheck also hard-codes rb/export.pdb - a path argument would help.
- [from T-036] RekordboxExport: no PVBR in the exported DAT; if a CDJ seeks VBR MP3s badly, generate the 400-entry index from the frame headers.
- [from T-044] tools/measure/drive.py stats(): the caiaqstat logcat line is now off by default; run `adb shell setprop debug.turntablet.caiaqstat 1` before starting the device (prop resets on reboot) or stats() returns "".
- [Adrian, 2026-11-29, 0.45.0] BUG: app crashes on open when the Audio 8 DJ is already plugged in. Opening with it unplugged, then plugging it in, works (auto-opens the right device). Likely the cold-start USB attach path (MainActivity intent / handleUsbAttach before the engine or VM is ready). Get `logcat -d -b crash` from the tablet first. P0.
- [Adrian, 2026-11-29] FEATURE: instant doubles: load the track playing on the other deck at the same position, tempo and play state (Serato-style). Needs a ticket.
- [Adrian, 2026-11-29, 0.45.0] rekordbox USB import (T-012) works: tracks with hot cues and grids loaded fine (light testing). USB export (T-036) not yet tested by Adrian.
- [2026-11-30, onn tablet] `uiautomator dump` crashes (NPE in AccessibilityNodeInfoDumper.childNafCheck) on the MIX view, so `tt.py ui`/`tap` and drive.py cannot read that screen; LIBRARY view dumps fine. Likely a Compose node with a null child; try `uiautomator dump --compressed` or a fallback in tt.py.
- [from T-074] app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt: add an "MT quality" (High/Light) row; for now it is only a long-press on the MT pill.
- [from T-076] app/src/main/res/drawable/ic_launcher_*.xml still use the old blue-black #0B0D10 (outside T-076's files)
- [from T-079] app/src/main/java/com/turntablet/dvs/ui/RecordBar.kt: `RecordingSection()` is no longer called (Settings -> Recording rebuilt in ui/settings/SettingsPages.kt); delete it once T-078 lands.
- [2026-12-14, T-080 follow-up] Background heap still grows ~5 MB/min after the poll-loop fix (11 -> 90 MB in 5 min backgrounded); ~1.5 h to OOM. Needs a heap dump (debuggable build) to find the remaining retainer. Until then: do not leave the app backgrounded for hours.
- [from T-082] app/src/main/java/com/turntablet/dvs/ui/library/TrackList.kt:307 CUES cell shows only hot cues; TrackEntry.memoryCount is now filled by browse/history - show it as a second number (e.g. "8+2") or tooltip (T-082 step 5; file was outside T-082's list).
