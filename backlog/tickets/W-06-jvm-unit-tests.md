# W-06: JVM unit-test task + first tests for the pure parsers

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | M | sonnet | low | no | W-02 |

**Files you may touch:** `gradle/libs.versions.toml`, `app/build.gradle.kts` (dependencies block only), `app/src/test/java/com/turntablet/dvs/**` (new), `tools/test.ps1` (new), `CLAUDE.md` (one line), visibility modifiers in `RekordboxPdb.kt` (private → internal only).

## Why
Nothing can currently be verified without the tablet. Cheaper agents need a
fast check that a parser change did not break parsing. `RekordboxAnlz.parse(ByteArray)`
is pure, and the PDB page/row code works on byte arrays.

## What to change
1. Add `junit = "4.13.2"` to the version catalog and `testImplementation(libs.junit)`.
2. `RekordboxAnlzTest`: port `cuetest.py` (in `backlog/recovered-tools/` or
   `tools/measure/`) — build PQTZ, PCOB and PCO2 sections byte-for-byte as that
   script does (big-endian) and assert the beats and cues `RekordboxAnlz.parse` returns.
3. `RekordboxPdbTest`: the page-header unpacking (13-bit `num_row_offsets` and
   11-bit `num_rows`, LSB-first across bytes 0x18-0x1A — see README "rekordbox
   USB sticks") and the DeviceSQL string decoder (short ASCII, long ASCII 0x40,
   UTF-16LE 0x90). Make those helpers `internal` if they are `private`; nothing else.
4. `tools/test.ps1`: same JAVA_HOME + output filter as `tools/build.ps1`, running
   `:app:testDebugUnitTest`.
5. CLAUDE.md "Testing reality": add "`tools/test.ps1` runs the JVM tests".

## Do NOT
- Add instrumented tests, Robolectric or mocking libraries.
- Change parser behaviour to make a test pass. If a test exposes a bug, mark it
  `@Ignore("bug: ...")` and add a line to `backlog/INBOX.md`.

## Acceptance
- [ ] `tools/test.ps1` runs at least 6 tests, all passing or ignored with an INBOX note.
- [ ] The standard build still passes.
