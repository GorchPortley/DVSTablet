# T-088: Plex album art

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Plex.kt`, the artwork loading/caching code
(grep for how local album art is shown), `ui/library/*.kt` / `ui/DeckPanel.kt` only where art is drawn,
`DjViewModel.kt`.

## Why (Adrian, 2026-12-15)
"Address why doesn't album art from Plex download?"

## What to do
1. Find out why: grep for how art is loaded for local files (embedded art / cache) and whether Plex
   tracks carry a `thumb`/`parentThumb` (album) URL at all in Plex.kt's parsing. Report the cause.
2. Fix: store the album's `parentThumb` (fallback `thumb`, `grandparentThumb`) when syncing, fetch it via
   `/photo/:/transcode?width=..&height=..&url=<thumb>&X-Plex-Token=...` (small, e.g. 256 px) on demand,
   cache it on disk keyed by album (an LRU size cap, e.g. 100 MB), and show it wherever local art shows.
   Offline (T-047 keep offline) tracks keep their art without network. Never on the main thread.
3. Export (T-059): if artwork export exists, include Plex art too; otherwise note it.

## Acceptance
- [ ] Cause written in the notes.
- [ ] Plex tracks show album art in the library and on the deck; it is cached and works offline after first view.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Browse a Plex album: covers appear. 2. Turn Wi-Fi off: covers of tracks already seen still show.
