# T-088: Plex album art

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tab | — |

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
- [x] Cause written in the notes.
- [ ] Plex tracks show album art in the library and on the deck; it is cached and works offline after first view.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Browse a Plex album: covers appear. 2. Turn Wi-Fi off: covers of tracks already seen still show.

## Implementation notes (2026-12-15, Sonnet 5.5)
- Cause: Plex.kt never read `thumb`/`parentThumb`, and the art pipeline (AlbumArt.ensure) only reads embedded tags from a local file, so Plex tracks were deliberately skipped (DjViewModel prefetch and fillArt); nothing ever fetched a cover.
- Fix: sync stores each track's `parentThumb` (fallback `thumb`, `grandparentThumb`) in `filesDir/plexthumbs.tsv` (PlexThumbs). No DB schema change. `AlbumArt.load` (already off the main thread) falls back to fetching `/photo/:/transcode` 256 px via `PlexApi.photo` (token in header), stored once per album in `cacheDir/plexart` (100 MB oldest-first cap), 3 parallel fetches, 60 s negative cache. Covers seen once work offline. Memory LRU unchanged (64).
- Export (T-059): no artwork export exists for Plex; not handled.
- Files changed: data/Plex.kt, data/AlbumArt.kt, DjViewModel.kt (small: PlexThumbs/Remote wiring, artGeneration bump after sync). No ui/library or DeckPanel edits needed (Cover already goes through AlbumArt.load).
- Build: BUILD SUCCESSFUL; tools/test.ps1 79 run, 0 failed
- Deviations from the ticket: none. Existing synced libraries need one re-sync to record thumbs.
