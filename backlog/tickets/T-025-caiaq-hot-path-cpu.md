# T-025: Two avoidable CPU costs on the USB audio thread

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | medium | yes | W-01 |

**Files you may touch:** `app/src/main/cpp/caiaq.h`, `app/src/main/cpp/caiaq.cpp`.

## Why
The engine renders inline on the USB thread, so every cycle there is latency budget.
1. `ByteRing` indexes with `buf[head % capacity()]` / `buf[tail % capacity()]`
   (`caiaq.h:65`, `:70`) on every byte in and out (several million per second).
   `capacity()` is a runtime value, so on armeabi-v7a (no hardware divide in
   the base ISA the NDK targets) each `%` is a call to `__aeabi_uidivmod`.
2. `pump()` does `std::fill(blockOut_.begin(), blockOut_.end(), 0.0f)`
   (`caiaq.cpp:667`) — `kMaxBlockFrames (1024) × channels` floats (8 192 for 8
   channels) every block, though a block uses far fewer frames.

## What to change
1. `ByteRing`: round the capacity up to a power of two where the buffer is
   allocated, store `mask_ = capacity - 1`, and index with `& mask_`. Head/tail
   stay free-running unsigned counters (wrap-around stays correct with a
   power-of-two size). Keep `size()`/`space()` arithmetic unchanged.
2. `pump()`: zero only `frames * channels` floats (the block actually rendered).
   First read `Engine::process` / the `AudioCallback` contract to confirm the
   engine writes (not only adds into) the output, or that nothing reads past
   `frames * channels`. If unsure, mark BLOCKED with what you found.

## Do NOT
- Change ring sizes, block sizes, URB counts, packet layout or any scheduling (CLAUDE.md rules 2 and 5).

## Acceptance
- [ ] No `%` on the ring's per-byte path.
- [ ] `pump()` no longer fills the whole `blockOut_`.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Play two decks through the Audio 8 for 5 minutes: sound is the same or better (no new crackle, no noise).
2. Optional: Setup → diagnostics, engine time figure should be equal or lower than before.
