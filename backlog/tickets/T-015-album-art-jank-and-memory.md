# T-015: Album art: main-thread decodes on every tap, full-size decodes, art lost on a flaky stick

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/AlbumArt.kt`, `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/audio/TrackDecoder.kt` (trim only), `README.md` (the one "Eviction removes the art" sentence).

## Why
1. `selectTrack` does `artGeneration++` after **every** selection
   (`DjViewModel.kt:~676`), even when the art already existed. `Cover`
   (`LibraryPane.kt:402-408`) is `remember(trackKey, generation) { AlbumArt.load(...) }`
   → `BitmapFactory.decodeFile` **on the main thread** for every visible row
   (~15) on every tap: a visible hitch each time.
2. `AlbumArt.ensure` decodes the embedded picture at full size
   (`BitmapFactory.decodeByteArray(raw, 0, raw.size)`, `AlbumArt.kt:55`) before
   scaling to 256 px. A 3000×3000 cover is a 36 MB bitmap in a 32-bit process,
   during `fillArt` over the whole library.
3. `ensure` writes the "no art" empty marker on **any** exception, so one
   transient USB read error hides that track's art permanently.
4. `PcmCache.trim` deletes `<key>.art` with the PCM (`TrackDecoder.kt:269`);
   thumbnails are tiny, and re-extracting needs the source (gone if the stick is unplugged).

## What to change
1. `AlbumArt.ensure`: decode bounds first (`inJustDecodeBounds = true`), pick
   the largest power-of-two `inSampleSize` that keeps the longest edge ≥ 256,
   then decode and scale as today. Write the empty marker **only** when the
   retriever returned no embedded picture; on an exception write nothing.
2. `AlbumArt`: add a small in-memory `android.util.LruCache<String, ImageBitmap>(64)`
   and `fun cached(key)`. `load` fills it.
3. `Cover`: load off the main thread —
   `val img by produceState(AlbumArt.cached(trackKey), trackKey, generation) { value = withContext(Dispatchers.IO) { AlbumArt.load(artDir, trackKey) } }`
   (have `load` return `ImageBitmap?`, converting once).
4. `selectTrack`: only `artGeneration++` if the art file did not exist before
   `ensure` and does now.
5. `PcmCache.trim`: stop deleting `.art`. Update README's sentence to say
   eviction removes the waveform with the PCM, and art is kept.

## Do NOT
- Change the 256 px thumbnail size or the art file format.

## Acceptance
- [ ] No `BitmapFactory` call runs during composition.
- [ ] Selecting a track whose art is cached does not bump `artGeneration`.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. In the library, tap through 10 tracks quickly: no stutter.
2. Scroll fast through a long list: covers fill in without jank.
