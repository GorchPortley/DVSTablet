# T-057: Rename and colour crates; move a track between crates

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tablet only | T-053 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/data/LibraryBackup.kt` (step 5 only),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (passing callbacks only).

## Why
- **Rename:** crate names will change while the system settles (e.g. moving
  to the `DS / Spy` folder convention). Today a crate can only be created or
  deleted (`createCrate`, `deleteCrate` in `Library.kt`), and deleting loses
  the work.
- **Colour:** rekordbox has eight track colours (`COLORS` in
  `RekordboxPdbWriter.kt`: Pink, Red, Orange, Yellow, Green, Aqua, Blue,
  Purple; written at track row byte 0x58, currently always 0). A colour per
  mood crate lets the CDJ show each track's mood at a glance after T-059.
- **Move:** re-sorting means taking a track out of one crate and putting it in
  another. Today that is `+` on one chip, then there's no remove from the UI at all.

## What to change
1. **Schema** (same version bump as T-053 if that has not shipped yet,
   otherwise v6): `crates.color INTEGER NOT NULL DEFAULT 0` (0 none, 1-8 =
   the rekordbox colour ids, same order as `COLORS`). `Crate` gains `color: Int = 0`.
2. `Library.renameCrate(id, name): Boolean` - user crates only; `false` on a
   name clash (the `UNIQUE` on `crates.name`). `Library.setCrateColor(id, color)`.
3. UI: when a user crate is selected, show `EDIT` next to `+ CRATE`. It opens
   the same inline text field, pre-filled, plus a row of eight colour dots
   and "none". SAVE renames/recolours; a clash shows "name taken" in `scanStatus`.
   Chips show their colour as a small dot before the name.
4. **Move / remove** (when viewing a user crate with a track highlighted):
   the chip `+` stays "add"; add a `MOVE` toolbar toggle - while on, a chip's
   `+` moves the track (add to target, remove from the open crate). Add a
   `REMOVE` toolbar button that takes the highlighted track out of the open
   crate (`library.removeFromCrate` already exists). Both reselect the next
   row, like T-055.
5. **Backup.** If T-054's `LibraryBackup.kt` exists, write each crate's
   `color` in the export and apply it on import (file wins when non-zero).

## Do NOT
- Allow renaming or colouring Plex crates (their `name` is a server id).
- Change track colours on export here - T-059 does that.

## Acceptance
- [ ] Rename keeps members and order; a clash is refused cleanly.
- [ ] Colour persists and shows on the chip.
- [ ] MOVE and REMOVE work and reselect the next row.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Select a crate, EDIT, rename to `DS / Spy`, pick Purple: chip renamed with a purple dot, same count.
2. Inside it, highlight a track, MOVE on, `+` on another crate: it leaves this crate and appears in the other.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: Library.kt (DB v6, crates.color, renameCrate, setCrateColor), DjViewModel.kt (editCrate, removeSelectedFromCrate, moveSelectedToCrate), LibraryPane.kt (EDIT, colour dots, MOVE/REMOVE), LibraryBackup.kt (colour exported and applied on import), MainActivity.kt (callbacks).
- Build: BUILD SUCCESSFUL; tools/test.ps1 66 run, 0 failed.
- Deviations from the ticket: schema is v6 (T-053 shipped v5) with an onUpgrade ALTER that keeps data. Remaining acceptance boxes need the tablet.
