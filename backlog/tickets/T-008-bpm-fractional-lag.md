# T-008: Detected BPM snaps to a coarse lattice (128 reads as 126.05 or 129.2)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | tablet only (no Audio 8) | W-01 |

**Files you may touch:** `app/src/main/cpp/analysis.cpp`.

## Why
`analysis.cpp:207-229` picks the tempo as an **integer** autocorrelation lag
in onset-flux frames (`bestLag`) and computes `bestBpm = 60.0 * frameRate / bestLag`.
At ~86 frames/s neighbouring lags are ~3 BPM apart around 128: a 128.00 BPM
track can only read 126.05 or 129.20 (README's "107.67 BPM" test track is
exactly the lattice value for lag 48). A ~1% tempo error drifts the grid by a
full beat in under two minutes, so auto-loops and beat jumps land off the beat
— likely a big part of why the grid editor "felt weak". The ×2 / ×0.5
candidates inherit the same error.

## What to change
1. In the lag loop, store every lag's normalised score in a
   `std::vector<double> acf(maxLag + 2, 0.0)` instead of only tracking the best.
2. After choosing `bestLag`, refine it with parabolic interpolation:
   ```cpp
   double frac = bestLag;
   if (bestLag > minLagUsed && bestLag + 1 <= maxLagUsed) {
       const double a = acf[bestLag - 1], b = acf[bestLag], c = acf[bestLag + 1];
       const double den = a - 2.0 * b + c;
       if (den < 0.0) frac = bestLag + std::clamp(0.5 * (a - c) / den, -0.5, 0.5);
   }
   double bestBpm = 60.0 * frameRate / frac;
   ```
3. Read `gridScore(...)` (same file). It must place beat k at
   `phase + k * period` computed in **double** and rounded per beat — not by
   adding a rounded period repeatedly. Fix it if it accumulates rounding.
4. Fine search: for each candidate `c` (after the existing 60-200 filter and
   the 85-175 preference), scan `c * (1 + s)` for `s` from -0.015 to +0.015 in
   steps of 0.0005 and keep the BPM with the best `gridScore`. Use that refined
   BPM (and its phase) as the candidate's value when comparing candidates.
5. Leave `res.bpm` unrounded (display code formats it).
6. Add the refined BPM and the score margin to the existing `LOGI("analysis: ...")` line.

## Do NOT
- Change the onset/flux front end, FFT size, or decimation.
- Change the first-beat folding (that is T-009).
- Re-analyse the library automatically. Existing tracks keep their stored BPM
  until the user presses re-analyse.

## Acceptance
- [x] BPM is no longer a function of an integer lag only.
- [x] Standard build passes.

## Verify
- Reason through the formula with frameRate ≈ 86.13: a true 128.00 BPM gives
  an integer-lag peak at 40 or 41 and a fractional lag near 40.37 → 128.0.

## Hardware test (Adrian, on the tablet — the Audio 8 is not needed)
1. In the library, re-analyse 3 tracks whose BPM you know exactly (for example a 128.00 house track, a 174 drum & bass track, a 140 track).
2. Read BPMs should be within ±0.1 of the true value (before: up to ±2).
3. Load one, set an 8-beat auto-loop at 3 minutes in: it should stay on the beat.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/cpp/analysis.cpp`
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none in the code. Added a local `lagBpmLog`/`marginLog` pair for the log line; margin = best preference-adjusted candidate score / runner-up (0 if only one candidate was in range).

### On-device re-analysis (SM-T510 over USB, Audio 8 not attached; logcat clean, `logcat -b crash` empty)
Library = one local folder source (`Music/Techstep 1995 - 2001`, all drum & bass); no track has a rekordbox BPM, so there was no rekordbox reference and no ~128 / ~140 track exists. Reference BPM was computed offline on the PC from the same mp3 (ffmpeg RMS envelopes in <200 Hz and >2 kHz bands, 110-sample frames at 22.05 kHz, comb-grid fit with linear interpolation, 0.005 BPM steps; independent of analysis.cpp's FFT-flux front end). First and second half of each track agree to <=0.12 BPM, so reference is good to about +-0.05. ID3 BPM tags are integers (161/168/175) and were not used. Old values were recorded before re-analysing (library detail row, 2 dp).

| Track | Old BPM / grid | New BPM / grid | Reference | New at reference octave | Within +-0.05? |
|---|---|---|---|---|---|
| Calyx & Teebee - Planet Neptune | 162.10 / 464 ms | 106.555 / 35 ms | 159.84 | x1.5 = 159.83 (-0.01) | yes (2:3 harmonic, see below) |
| Optical - Grey Odyssey | 166.71 / 35 ms | 83.472 / 395 ms | 166.90 | x2 = 166.94 (+0.04) | yes (half-time) |
| Bad Company - Night-Train | 175.19 / 116 ms | 87.045 / 163 ms | 174.10 | x2 = 174.09 (-0.01) | yes (half-time) |

Old errors against the same reference: Grey Odyssey -0.19, Night-Train +1.09, Planet Neptune: the old analyser alone reads 107.67 for it (lattice, lag 48), so the stored 162.10 was evidently hand-set (+2.26).

Result: the fractional-lag + fine-search refinement delivers the intended precision (the *displayed* BPM is NOT within +-0.05 of the true tempo on any of the three, because of the octave picked, below). Octave problem, found while verifying and NOT fixed here (out of scope, logged in INBOX): once the grid score is accurate, the sparse half-time grid scores above 1.15x the full-time grid on drum & bass, so tracks read at half tempo (83.5, 87.0) or at the autocorrelation's 1.5-beat lag (106.6 for a 159.8 track; its x2 candidate is out of range). Offline run of old vs new analysis.cpp on 40 cached PCMs: the old code already read ~85-89 for most DnB (stored 172/175 values look hand-doubled with x2), and 9 of 40 tracks that old code read full-time (139-170) now read half-time (70-85). Hardware-test step 2 as written ("within +-0.1 of the true value") will therefore fail on DnB until octave selection is addressed; `x2` in the editor fixes a half-time read and the doubled value is accurate.

Side effect to know about: re-analysing overwrote Planet Neptune's hand-set 162.10 and all three grids (authorised). Night-Train's first re-analysis ran on a half-length cached PCM from a transient bad decode (stored duration briefly became 2:56); I moved that cache file aside, let the app re-decode (full 62.6 MB) and re-analysed, so duration is back to 5:55.
