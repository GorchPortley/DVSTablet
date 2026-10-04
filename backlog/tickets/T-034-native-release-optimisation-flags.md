# T-034: Release native code builds at -O2, not the intended -O3

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P3 | S | sonnet | medium | yes | W-02 |

**Files you may touch:** `app/build.gradle.kts` (externalNativeBuild block), `app/src/main/cpp/CMakeLists.txt`.

## Why
`cppFlags += listOf("-O3", "-ffast-math", "-fno-finite-math-only")` lands in
`CMAKE_CXX_FLAGS`, and the release build type (RelWithDebInfo) appends `-O2`
after it — the generated `compile_commands.json` shows both, with `-O2` last,
so release audio code is `-O2`. Debug builds get `-O3`.

## What to change
1. Remove `-O3` from `cppFlags` (keep the two math flags there).
2. In `CMakeLists.txt` add
   `target_compile_options(turntable PRIVATE $<$<CONFIG:RelWithDebInfo,Release>:-O3>)`
   (target options come after the config flags, so it wins).
3. Build, then check `app/.cxx/RelWithDebInfo/*/armeabi-v7a/compile_commands.json`: `-O3` must appear after `-O2`.

## Do NOT
- Remove `-ffast-math`/`-fno-finite-math-only`.

## Acceptance
- [x] Release compile lines end with `-O3`.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Play two decks through the Audio 8 for 5 minutes and scratch: no new artefacts. If anything sounds worse, revert this commit.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/build.gradle.kts` (dropped `-O3` from cppFlags), `app/src/main/cpp/CMakeLists.txt` (added generator-expression `-O3` target option for RelWithDebInfo/Release).
- Build: BUILD SUCCESSFUL; `tools/test.ps1`: 29 run, 0 failed. APK still contains `lib/armeabi-v7a/libturntable.so` (and arm64-v8a).
- Verified: regenerated `app/.cxx/RelWithDebInfo/1c5v5b5c/{armeabi-v7a,arm64-v8a}/compile_commands.json` — all 8 compile lines per ABI now read `... -O2 -g -DNDEBUG ... -Wall -Wno-unused-parameter -O3 -o ...`.
- Deviations from the ticket: none
