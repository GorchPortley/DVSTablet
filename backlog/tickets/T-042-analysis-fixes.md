# T-042: Analyser fixes from the inbox (silence, short tracks, DnB octave, speed)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | sonnet | medium | tab | — |

**Files you may touch:** `app/src/main/cpp/analysis.cpp`, `app/src/main/cpp/analysis.h`, new tests under `app/src/test/cpp/` (host-built like `mixer_test.cpp`).

## Why (from backlog/INBOX.md; confirm each premise before changing it)
1. Silence / beatless tracks report a confident ~187-191 BPM; they should report 0.
2. Tracks under ~0.7 s return before writing the waveform file.
3. Octave choice: after T-008's fine search, ~174 BPM DnB reads ~87 and a 159.8 track reads 106.6 (1.5-beat autocorrelation lag). The 85-175 bonus covers both 87 and 174. Prefer the candidate with the strongest on-beat minus off-beat contrast; when two candidates are an octave apart and both in 85-180, prefer the faster one unless its contrast is clearly worse.
4. Per-bin `std::abs(complex)`: replace with `sqrtf(re*re+im*im)` and precomputed twiddles if the FFT is hand-written.

## Do NOT
- Change the waveform file format or the result struct's meaning.
- Touch the beat-grid "1" fold just done in T-009.

## Acceptance
- [x] A host test feeds synthetic signals: silence -> 0 BPM; a 174 BPM click track -> 174 (not 87); a 128 click -> 128; a 0.5 s file -> waveform written.
- [x] Standard build passes.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: app/src/main/cpp/analysis.cpp, app/src/test/cpp/analysis_test.cpp, app/src/test/cpp/stub/android/log.h (host stub, test-only).
- Silence gate (peak or onset energy ~0) plus a beatless gate (autocorrelation peak under 1.5x its mean over the lag range; noise 1.15, clicks 13+) report 0 BPM.
- Waveform is written before the short-track early return (helper writeWaveform).
- Octave: candidates x1, x2, x0.5, x1.5; a faster octave partner in 85-180 wins unless its on-beat minus off-beat contrast is under 0.7x; the 3/2 candidate needs 1.2x contrast.
- FFT uses precomputed twiddles and sqrt(re^2+im^2).
- Host test (gnu++17, command in file header): silence/noise 0; clicks 174/128/140/160/90 correct; 0.5 s file writes waveform. Not checked on real music (thresholds are conservative).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: added x1.5 candidate for the 159.8 -> 106.6 case; added beatless gate for ambient.

## Hardware test (Adrian)
1. RE-ANALYSE three DnB tracks that read ~87: they now read ~174. A house track still reads right.
2. A track with a long silent intro or an ambient track reads 0 / "—" rather than ~190.
