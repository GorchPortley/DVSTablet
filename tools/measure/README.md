# Measurement and analysis tools

- **cuetest.py** — Round-trip test for the ANLZ cue parsing.
- **depth.py** — Queue depth, retested under the current architecture. [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **drive.py** — Drive the TurnTablet setup sheet over adb, by label rather than hard-coded pixel.
- **loaded.py** — Compare sample rates with the engine under real load. [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **pdbcheck.py** — Faithful port of RekordboxPdb.kt / RekordboxAnlz.kt, run against a real rekordbox export.
- **phase.py** — Count dropped/repeated samples from an ANALOG loopback of a sine.
- **ramp.py** — Decode a loopback capture of the ramp test signal.
- **rateload.py** — Sample rate under load, on the build that pre-faults the track pages. [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **rates.py** — Does the sample rate matter? [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **reps.py** — Repeat each candidate config so run-to-run variance does not get mistaken for an effect. [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **spec.py** — Spectral peak of a capture, by Goertzel scan - no numpy needed.
- **sweep.py** — Sweep through various configurations and capture the results. [historical experiment — results are in the main README; do not re-run to re-litigate settled settings]
- **tclevel.py** — Measure the actual condition of the control-vinyl signal on an input.
- **verify_timecode.py** — End-to-end check of the timecode algorithm and constants used in timecode.cpp.
