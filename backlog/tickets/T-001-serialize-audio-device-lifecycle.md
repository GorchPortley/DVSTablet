# T-001: Serialize audio-device start/stop across threads

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | M | sonnet | medium | yes | W-01 |

**Files you may touch:** `app/src/main/cpp/jni_bridge.cpp`, `app/src/main/cpp/engine.cpp`, `app/src/main/cpp/engine.h`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/audio/Devices.kt`.

## Why
`Engine::startDevice` / `stopDevice` (`engine.cpp:58-85`) mutate `device_`
(a `unique_ptr`) with no lock, and are called from several threads at once:
- `connectNativeInstruments` (`DjViewModel.kt:~295`) launches a new
  `Dispatchers.IO` coroutine on every permission callback, each doing
  `nativeStopDevice()` → `UsbAudio.openFd()` → `nativeStartCaiaq()`.
- `connectAndroidAudio` does the same on another IO coroutine.
- `disconnectAudio()` and `onCleared()` call `nativeStopDevice()` on Main.
- Setup's diagnostics/name/last-error calls read `g_engine.device()` from Main.

Two quick taps (sample rate / buffer chips, or connect pressed twice while the
permission dialog is open — each press registers another receiver) give two
threads in `stopDevice`: one joins the stream thread while the other
`device_.reset()`s the object underneath it → `std::terminate`, double free,
or `openFd()` closing an fd the other thread's stream is still issuing ioctls
on. The comment in `connectNativeInstruments` already says reconnecting
without care "crashes the app".

Also: on the failure path `startDevice` does `device_.reset()` and the JNI side
may then read the error from the destroyed device.

## What to change
1. **Native lock.** In `jni_bridge.cpp` add `static std::mutex g_lifecycle;`
   and take `std::lock_guard<std::mutex> lk(g_lifecycle);` at the top of every
   JNI function that starts/stops/queries the device: `nativeStartCaiaq`,
   `nativeStartAAudio`, `nativeStopDevice`, `nativeAudioDiagnostics`,
   `nativeDeviceName`, `nativeLastError`, `nativeSampleRate`, and
   `nativeSetTimecodeFormat`. (Grep `JNIEXPORT` for the exact names.) The audio
   thread never calls JNI, so this lock is never taken on the audio path.
2. **Error string survives.** In `Engine::startDevice`, before
   `device_.reset()` on failure, copy the device's error text into a new
   `std::string lastStartError_` member (grep how `nativeLastError` reads it
   today and mirror that); make the JNI read the copy when no device exists.
3. **Kotlin serialization.** In `DjViewModel` add
   `private val deviceDispatcher = Dispatchers.IO.limitedParallelism(1)` and use
   it for every coroutine that calls `nativeStart*` / `nativeStopDevice` /
   `UsbAudio.openFd` / `closeConnection`. Move `disconnectAudio()`'s native stop
   + `closeConnection()` into `viewModelScope.launch(deviceDispatcher)` (update
   `audio = AudioStatus()` on Main after). Leave `onCleared()` calling
   `nativeStopDevice()` directly — the native lock now protects it.
4. **One permission request at a time.** In `UsbAudio.requestPermission`
   (`audio/Devices.kt`), if a request for the same device is already pending,
   do not register a second receiver; keep the newest callback instead.

## Do NOT
- Take `g_lifecycle` (or any lock) inside `Engine::process`, `CaiaqDevice`
  stream code, or AAudio callbacks.
- Change caiaq streaming logic or connection parameters.

## Acceptance
- [x] Every JNI function listed in step 1 holds `g_lifecycle`.
- [x] No `nativeStart*`/`nativeStopDevice` call remains outside `deviceDispatcher` except in `onCleared()`.
- [x] Standard build passes.

## Verify
- `grep -n "g_lifecycle" app/src/main/cpp/jni_bridge.cpp` shows one lock per listed function.
- `grep -n "nativeStopDevice\|nativeStartCaiaq\|nativeStartAAudio" DjViewModel.kt` — each is inside a `deviceDispatcher` launch (or `onCleared`).

## Hardware test (Adrian, on the tablet)
1. Connect the Audio 8 DJ, play a track on deck 1.
2. In Setup, tap through sample-rate and buffer chips quickly (5+ taps in 2 s). App must not crash; audio returns within ~2 s.
3. Tap Disconnect, then the Audio 8 entry twice fast. One permission dialog at most; connects once.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `cpp/jni_bridge.cpp`, `cpp/engine.cpp`, `cpp/engine.h`, `DjViewModel.kt`, `audio/Devices.kt`.
- Build: BUILD SUCCESSFUL. Smoke test on the tablet (no Audio 8 DJ attached): installed, launched, 6 s, no crash-buffer entries, no TurnTablet errors, process alive.
- Deviations from the ticket: small additions only. (1) `g_lifecycle` is also taken in `nativeInputChannels` / `nativeOutputChannels` (they read `g_engine.device()` too). (2) Step 2: the engine keeps `lastStartError_`; the two start JNIs copy it into the existing `g_lastError` (replaces the use-after-free `raw->lastError()` read), so `nativeLastError` is unchanged and still also covers caiaq `open()` failures. (3) Step 4: a pending request is keyed by `device.deviceName`; if the pending one was registered through a different `Context` (activity gone, receiver dead) it is dropped and re-requested, otherwise the callback is replaced.
- Acceptance: native lock covers every JNI that touches the device or `g_lastError`; every `nativeStart*`/`nativeStopDevice` is inside `deviceDispatcher` except `onCleared()`. Concurrency itself is only verifiable on hardware (see Hardware test).
