# T-008: Detected BPM snaps to a coarse lattice (128 reads as 126.05 or 129.2)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | medium | tablet only (no Audio 8) | W-01 |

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
- [ ] BPM is no longer a function of an integer lag only.
- [ ] Standard build passes.

## Verify
- Reason through the formula with frameRate ≈ 86.13: a true 128.00 BPM gives
  an integer-lag peak at 40 or 41 and a fractional lag near 40.37 → 128.0.

## Hardware test (Adrian, on the tablet — the Audio 8 is not needed)
1. In the library, re-analyse 3 tracks whose BPM you know exactly (for example a 128.00 house track, a 174 drum & bass track, a 140 track).
2. Read BPMs should be within ±0.1 of the true value (before: up to ±2).
3. Load one, set an 8-beat auto-loop at 3 minutes in: it should stay on the beat.
