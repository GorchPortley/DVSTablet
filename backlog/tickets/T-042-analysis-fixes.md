# T-042: Analyser fixes from the inbox (silence, short tracks, DnB octave, speed)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | M | sonnet | medium | tab | — |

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
- [ ] A host test feeds synthetic signals: silence -> 0 BPM; a 174 BPM click track -> 174 (not 87); a 128 click -> 128; a 0.5 s file -> waveform written.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. RE-ANALYSE three DnB tracks that read ~87: they now read ~174. A house track still reads right.
2. A track with a long silent intro or an ambient track reads 0 / "—" rather than ~190.
