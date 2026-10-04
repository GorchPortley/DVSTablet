# T-030: Android-audio timecode input never works: RECORD_AUDIO is not requested

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | S | haiku | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/MainActivity.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
The manifest declares `RECORD_AUDIO`, but it is a runtime permission and
nothing requests it. On the Android-audio path, opening the input stream
fails and the device quietly runs output-only, so timecode via a class-compliant
interface cannot work. (The Audio 8 DJ path uses USB directly and is unaffected.)

## What to change
1. In `MainActivity`, register
   `registerForActivityResult(ActivityResultContracts.RequestPermission())`.
2. When the user connects Android audio **with an input selected** and the
   permission is not granted, request it first; on grant, connect; on denial,
   connect output-only and set the status to "Microphone permission is needed for timecode input".

## Acceptance
- [x] Choosing an Android-audio input prompts for the permission once.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Haiku)
- Files changed: MainActivity.kt, DjViewModel.kt
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
- Fix: connectAndroidAudio now accepts optional statusNote param to prevent overwrite by refreshAudioStatus
