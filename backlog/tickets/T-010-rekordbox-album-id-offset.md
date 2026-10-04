# T-010: rekordbox import reads the wrong field as album id (albums blank or all the same)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P1 | XS | haiku | low | no (a stick to confirm) | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxPdb.kt`.

## Why
`RekordboxPdb.kt:263`:
`val albums = shiftedNames(bytes, lenPage, tables, T_ALBUMS, 0x10, 0x15, 0x16)`
reads the album row's id at offset 0x10. In Deep Symmetry's spec
(`rekordbox_pdb.ksy`, `album_row`) the layout is: `subtype` u2 @0x00,
`index_shift` u2 @0x02, unknown u4 @0x04, `artist_id` u4 @0x08, **`id` u4 @0x0c**,
unknown u4 @0x10, unknown u1 @0x14, name offsets @0x15/@0x16. 0x10 is usually
zero, so every album maps to key 0: tracks show the last album parsed or blank.
README lists titles/artists/keys/tempo as verified — not albums.

## What to change
1. Confirm the layout first:
   `curl -sL https://raw.githubusercontent.com/Deep-Symmetry/crate-digger/main/src/main/kaitai/rekordbox_pdb.ksy | grep -n -A 30 "album_row:"`
   (if that path 404s, find the .ksy in the crate-digger repo). If `id` is not
   at 0x0c, set this ticket BLOCKED with what you found.
2. Change `0x10` to `0x0c` in that call. Add a short comment naming the spec field.

## Do NOT
- Change the artist call or any other offset.

## Acceptance
- [x] Album id offset matches the spec.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Re-import the rekordbox stick. Album names in the library match rekordbox.

## Implementation notes (2026-10-04, haiku)
- Files changed: `app/src/main/java/com/turntablet/dvs/data/RekordboxPdb.kt` (line 263)
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
