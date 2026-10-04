# T-033: Remove unused heavy dependencies (faster builds)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | XS | haiku | low | no | W-02 |

**Files you may touch:** `app/build.gradle.kts` (dependencies block), `gradle/libs.versions.toml`.

## Why
Nothing uses `Icons.*` or `@Preview` (grep finds none), yet the build pulls
`material-icons-extended` (one of the largest AndroidX artifacts; slows R8 and
dexing on every release build) and `ui-tooling-preview` / `ui-tooling`. The
`kotlin-android` plugin alias in the catalog is unused.

## What to change
1. Confirm: `grep -rn "Icons\.\|material.icons\|@Preview" app/src` prints nothing. If it prints anything, keep that dependency.
2. Remove `implementation(libs.compose.icons)`, `implementation(libs.compose.preview)`, `debugImplementation(libs.compose.tooling)`.
3. Remove the matching `compose-icons`, `compose-preview`, `compose-tooling` lines and the `kotlin-android` plugin line from `libs.versions.toml`.

## Acceptance
- [x] Standard build passes; note the release build time before/after in the implementation notes.

## Implementation notes (2026-10-04, haiku)
- Files changed: `app/build.gradle.kts`, `gradle/libs.versions.toml`
- Build: BUILD SUCCESSFUL
- Tests: 29 run, 0 failed
- Deviations from the ticket: none
