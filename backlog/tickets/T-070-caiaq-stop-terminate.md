# T-070: App aborts when the Audio 8 stream stops after a USB error

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | S | opus | low | yes | — |

**Files you may touch:** `app/src/main/cpp/caiaq.cpp` (`CaiaqDevice::stop`).

## Found (tablet crash buffer, 2026-12-13 18:33, 18:34, 20:10)
SIGABRT "terminating" in `std::thread::~thread` <- `~CaiaqDevice` <- `nativeStopDevice`.
The stream thread clears `running_` itself on a USB error (REAPURB fails when the Audio 8 drops
out or loses power) and on exit. `stop()` returned early when `running_` was already false, so
`thread_` was never joined and destroying it called `std::terminate`.

## Change
`stop()` always clears `running_` and joins a joinable thread (as `PioneerDjmDevice::stop` does).

## Hardware test (Adrian)
1. Playing through the Audio 8, pull its USB (or its power), wait 3 s, plug it back: the app does not close; it reconnects.
