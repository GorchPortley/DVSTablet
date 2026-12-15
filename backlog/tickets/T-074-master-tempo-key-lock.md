# T-074: Master tempo (key lock): change speed without changing pitch

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | L | opus | high | yes | — |

**Files you may touch:** `app/src/main/cpp/player.h`, `app/src/main/cpp/player.cpp`, `app/src/main/cpp/engine.cpp`,
a new `app/src/main/cpp/timestretch.{h,cpp}`, a vendored library under `app/src/main/cpp/third_party/<lib>/`
(with its LICENSE), `app/src/main/cpp/CMakeLists.txt`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt`
(grep first, rule 7), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt`, `app/src/main/java/com/turntablet/dvs/data/Keys.kt` (T-071's pitch shift),
`README.md`, host tests under `app/src/test/cpp/`.

## Why (Adrian, 2026-12-14)
"Add master tempo mode to preserve pitch." Pioneer calls it MASTER TEMPO, Serato/Traktor KEY LOCK:
pitch-fader changes alter tempo only; the key stays.

## What to change
1. **Library choice (research first, note it in the README):** a time-stretcher that is
   real-time capable on a mid-range ARM tablet, licence-compatible with GPL-3, and can run with no
   allocation after setup. Candidates: Signalsmith Stretch (MIT, header-only), SoundTouch
   (LGPL-2.1), Rubber Band (GPL-2+; its R3 engine may be too heavy). Prefer quality at DJ tempo
   ranges (±8-16%) and low latency. Vendor the source; no network fetch at build time.
2. **Per-deck MT pill**, saved in Settings, default off. With MT on, the player renders through
   the stretcher at ratio = playback speed, with pitch preserved.
3. **Where key lock must let go** (all DJ software does this): scratching, back-spins, stopping
   and starting, and speeds outside a band (e.g. |speed - 1| > 0.25, or speed < 0.1) play
   unstretched (normal vinyl behaviour), with a short crossfade between paths. In ABS/REL that
   means key lock follows the record only while it is spinning near nominal speed. Smooth the
   ratio fed to the stretcher so turntable wow and timecode jitter do not warble the pitch.
4. **Real-time rules (CLAUDE.md 1):** all stretcher buffers allocated when a deck loads (or at
   engine start), never in the callback; no locks, logging, I/O, JNI on the audio/USB thread.
   Measure CPU: report per-block render time with MT on for both decks (use the existing
   diagnostics counters; no logging on the audio path). If two decks of MT do not fit the
   budget at the current period, say so and offer the cheaper setting.
5. **Latency:** the stretcher adds delay; compensate the reported deck position (waveform,
   cues, quantize T-072, slip T-073, zones T-067) so the playhead still matches what is heard.
6. T-071 key matching: with MT on, the deck's key is its original key (no pitch shift).
7. With MT off on every deck, the audio path is exactly as now.

## Do NOT
- Touch caiaq output scheduling (rule 5). Add a dependency that downloads at build time.

## Acceptance
- [ ] MT on, INT at +8%: tempo up, key unchanged (a sustained note stays the same pitch); no clicks.
- [ ] MT on, REL: scratching sounds like normal vinyl; letting go returns to key-locked play without a jump.
- [ ] Two decks with MT on, playing for 10 minutes: no new dropouts (compare starvation counters to MT off).
- [ ] MT off: unchanged. Standard build passes; host tests pass.

## Hardware test (Adrian)
1. INT, MT on, pitch +8%: the track is faster but stays in key against the other deck at 0%.
2. REL, MT on: ride the pitch fader ±6% - tempo follows, key does not. Scratch: sounds like vinyl.
3. Both decks MT on for a whole mix: no new crackles.

## Implementation notes (2026-12-14, Opus 5.5)
- Files changed: `app/src/main/cpp/timestretch.{h,cpp}` (new), `player.h`, `player.cpp`,
  `CMakeLists.txt`, `jni_bridge.cpp` (`nativeSetKeyLock`), `NativeEngine.kt`, `DjViewModel.kt`
  (`keyLockDecks`, `toggleKeyLock`, key match uses ratio 1.0 for an MT deck), `ui/DeckPanel.kt`
  (MT pill), `data/Settings.kt` (`key_lock_<deck>`), `README.md` ("Master tempo"),
  `app/src/test/cpp/keylock_test.cpp` (new).
- Build: BUILD SUCCESSFUL (release, both ABIs). `tools/test.ps1`: 77 run, 0 failed. Host tests:
  keylock, slip, quantize, cue_zones, mixer, pioneer_djm, analysis all pass.
- Deviations from the ticket: no library vendored. None of the candidates was on disk and the
  session had no clearance to download one, so the stretcher is an in-house WSOLA (GPL-3) that
  reads segments straight from the in-memory track, each anchored to the playhead: no buffers
  to allocate, audio within ~+-10 ms of the playhead (host: worst 2.5 ms), so step 5's latency
  compensation is not needed and position reporting is unchanged. Signalsmith Stretch (MIT) is
  the documented upgrade path behind `TimeStretch::render()`. CPU is a host-benchmark estimate
  only (two MT decks ~4x the vinyl path, ~1.1% of a desktop core); no on-device figure yet - read
  the caiaq diagnostics' max process time / late blocks with MT on vs off. Step 4's "report
  per-block render time" uses those existing counters; no new counter was added.
- "MT off: unchanged" box left unticked (needs the tablet), though with MT off `renderPath()` is
  `renderChunk()` and no other path changes.

## Implementation notes, follow-up: Signalsmith Stretch (2026-12-14, Opus 5.5)
- Files changed: `timestretch.{h,cpp}` (new `HqStretch` wrapping Signalsmith Stretch, `StretchQuality`),
  `player.{h,cpp}` (quality switch, `hq_` configured in `init()`), `CMakeLists.txt` (the two vendored
  include dirs, no FetchContent / backends), `jni_bridge.cpp` + `NativeEngine.kt`
  (`nativeSetKeyLockQuality`, grepped first), `DjViewModel.kt` (`keyLockLight`, `toggleKeyLockQuality`),
  `data/Settings.kt` (`key_lock_light`), `ui/DeckPanel.kt` (MT pill: long-press = quality, label
  `MT` / `MT·L`), `README.md`, `app/src/test/cpp/keylock_test.cpp` (High tests + both-quality benchmark).
- "MT quality": High (Signalsmith, default) / Light (WSOLA), app-wide, saved. Same `render()` contract,
  so the gate, 5 ms vinyl crossfade, release rules and MT-off path are unchanged. A quality change on a
  key-locked deck lets go and re-engages on the new stretcher.
- Preset: `presetCheaper` + split computation (host: 0.68x the CPU of `presetDefault`). Configured in
  `Player::init()` only. Header audit: process/seek/reset reuse `configure()`-sized buffers
  (assign/resize within capacity); pitch map (peaks vector) off since transpose = 1; RNG seeded.
- Latency 6720 frames (input 2400 + output 4320 = 140 ms) compensated by reading the input ahead of the
  playhead by `inputLatency + speed * outputLatency`; reported positions unchanged (step 5).
  Host: clicks within 0.6 ms of the playhead at 0.92/1.0/1.08x and over a +-6% ride.
- Engage and jumps use `reset()` + `seek()` (no spectra computed in that block), not `outputSeek()` (2.9 ms
  host spike in one block). The WSOLA bridges the first 90 ms, then a correlation-scaled 5 ms fade hands
  over (level holds even out of phase). Loops shorter than ~100 ms play on the WSOLA.
- Pitch: 1 kHz at 1.08x/0.92x from 48 k and 44.1 k tracks stays 1000.01 Hz (FFT peak).
- CPU (host, two decks, 192-frame block): High ~115 us mean, Light ~27 us, vinyl ~6 us; jump blocks no
  worse. Tablet estimate 0.4-0.5 ms per 4 ms block on an A76, 1-1.5 ms on an A55. Default left at High;
  measure on the onn (caiaq max process time / late blocks, MT High vs Light vs off).
- Build: BUILD SUCCESSFUL (release, armeabi-v7a + arm64-v8a). `tools/test.ps1`: 77 run, 0 failed. Host
  tests keylock, slip, quantize, cue_zones, mixer, pioneer_djm, analysis all pass.
- Deviations: quality is a long-press on the MT pill, not a Setup row (SetupSheet.kt is not in this
  ticket's files; noted in INBOX). Bridge via WSOLA after jumps (see above) instead of a primed
  `outputSeek()`.
- Extra hardware test: 4. MT on, long-press MT (shows MT·L), then again (MT): no crackle at the switch;
  with two decks on High for a whole mix, no new crackles (else switch to Light and report).
