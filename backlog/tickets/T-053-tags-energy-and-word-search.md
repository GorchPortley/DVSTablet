# T-053: Tags and energy on tracks; search matches every word

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | tablet only | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (only to pass new callbacks into `LibraryPane`).

## Why
Adrian is sorting ~5000 jungle/dubstep tracks into mood crates ("DS Spy",
"JG Darkside"...) and wants a second layer on each track: an **energy** level
(1-5) and free **tags** for the job a track does in a set (`#peak`, `#roller`,
`#intro`, `#dread`...). The library has nowhere to keep either.

Search can't do it either. `Library.browse()` matches the whole term as one
phrase against four columns:

```kotlin
" AND (t.title LIKE ? OR t.artist LIKE ? OR t.album LIKE ? OR t.label LIKE ?)"
```

so genre is never searched, and "#peak #spy" looks for that literal string.
Because search already combines with the open crate, word-by-word search over
tags gives Adrian "peak-time tracks inside DS / Spy" with no new UI.

**rekordbox fit (matters for T-059/T-060):** both fields are chosen so they
survive a USB export. Energy 0-5 maps one-to-one onto rekordbox's star
rating (track row byte 0x59), and tags travel as plain text in the COMMENTS
field (track row string 16), which CDJs show and can browse by. So tags stay
plain, space-separated `#words` - nothing that would look wrong on a CDJ screen.

## What to change
1. **Schema v5.** `SQLiteOpenHelper(context, "library.db", null, 4)` -> `5`.
   In `onCreate`'s `CREATE TABLE tracks` add
   `tags TEXT NOT NULL DEFAULT ''` and `energy INTEGER NOT NULL DEFAULT 0`.
   In `onUpgrade` add `if (oldVersion < 5) { ALTER TABLE tracks ADD COLUMN tags ...; ALTER TABLE tracks ADD COLUMN energy ... }`.
2. **Model.** `TrackEntry` gains `val tags: String = ""` and `val energy: Int = 0`
   (0 = not set, 1-5). Read both in `Library.query()`.
3. **Writers.** `Library.setEnergy(id: Long, energy: Int)` (clamp 0..5) and
   `Library.setTags(id: Long, tags: String)`. `setTags` normalises: split on
   whitespace and commas, lowercase, add a leading `#` if missing, drop
   duplicates, sort, join with single spaces. `Library.topTags(n: Int): List<String>`
   = most used tags (split in Kotlin and count; the table is small).
4. **Search, word by word.** In `browse()`, split `term` on whitespace. Each
   word must match (AND) at least one of title, artist, album, label, genre,
   tags (OR). Two special forms instead of a text match:
   `e:N` -> `t.energy = N`, `e:N+` -> `t.energy >= N`. Keep binding with
   `?` placeholders; keep the existing argument-order trick for the crate JOIN.
5. **Sort by energy.** Add `"energy" -> "t.energy DESC, t.artist COLLATE NOCASE, t.title COLLATE NOCASE"`
   to `browse()`'s `when (sort)`, and `"energy" to "NRG"` to the sort list in
   `LibraryPane` (`listOf("artist" to "ARTIST", ...)`).
6. **Editing, in `TrackEditBar`.** An energy row of five small toggles
   (tap the lit one again -> 0), a single-line tags field that saves on Done /
   focus loss, and up to 8 quick-tag chips from `topTags(8)` that toggle that
   tag on the selected track. ViewModel: `setSelectedEnergy(Int)` and
   `setSelectedTags(String)`: write on `Dispatchers.IO`, then replace
   `selectedTrack` with the updated copy and `refreshLibrary()`.
7. **Track row.** A narrow `E` column showing the energy digit (blank for 0),
   next to BPM.

## Do NOT
- Add `tags` or `energy` to `upsertTrack()`'s `ContentValues`. That update
  runs on every rescan and every rekordbox import and would wipe them (the
  same class of bug as T-005). `db.update` only touches the columns given,
  so leaving them out keeps them.
- Use FTS or a separate tags table. A LIKE over ~5000 rows is fast enough.
- Touch Plex sync or the rekordbox import/export (T-059 and T-060 do that).
- Invent a tag syntax beyond plain `#word` (no colons, brackets or emoji): tags end up in the CDJ COMMENTS field.

## Acceptance
- [ ] Fresh install and upgrade from v4 both work; existing crates and cues survive the upgrade.
- [ ] Energy and tags can be set on the selected track and persist across app restarts.
- [ ] A rescan of the folder keeps tags and energy.
- [ ] Search `spy #peak` returns only rows matching both words; `e:4+` works; genre is now searchable.
- [ ] Search inside an open crate still narrows that crate.
- [ ] NRG sort works.
- [x] Standard build passes.

## Verify
- Build. Unit-test `setTags` normalisation if `RekordboxWriterTest`-style JVM tests can reach it; otherwise reason through ` #Peak,roller  peak` -> `#peak #roller`.

## Hardware test (Adrian)
1. Select a track, set energy 4 and tags `peak, dread`. Restart the app: still there.
2. RESCAN the folder: still there.
3. Open a crate, search `#peak`: only tagged tracks in that crate. Search `e:4+`.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: Library.kt (schema v5 + onUpgrade, TrackEntry tags/energy, setEnergy/setTags/topTags, top-level normaliseTags, word-by-word browse(), energy sort), DjViewModel.kt (quickTags, setSelectedEnergy, setSelectedTags), LibraryPane.kt (ENERGY/TAGS row in TrackEditBar, E column, NRG sort), MainActivity.kt (callbacks).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: tapping a lit energy level clears it, done in the ViewModel. Normalisation of " #Peak,roller  peak" to "#peak #roller" reasoned through, not unit-tested. Tablet acceptance boxes left unticked. T-047/T-056 select mode and undo untouched.
