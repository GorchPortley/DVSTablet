# TurnTablet

A DVS (digital vinyl system) for Android tablets. Play the music on your
tablet with timecode control vinyl through a Native Instruments **Audio 8 DJ**
(or a Pioneer DJM mixer), with no laptop.

The core idea: **there is no software mixer in DVS mode.** Each deck goes out
of its own stereo pair on the interface, so your hardware mixer stays in
charge, just like turntables. For controller-only setups there is a separate
**Internal mixer** mode.

> **Download:** the latest APK is on the
> [Releases page](../../releases/latest). The design notes, measurements and
> driver internals are in [docs/DESIGN.md](docs/DESIGN.md).

---

## Contents

- [Requirements](#requirements)
- [Install](#install)
- [Quick start](#quick-start)
- [Features](#features)
- [Troubleshooting](#troubleshooting)
- [Building from source](#building-from-source)
- [Project layout](#project-layout)
- [Licence](#licence)

## Requirements

### Tablet

| | Minimum | Notes |
|---|---|---|
| Android | **10 (API 29)** | Tested on Android 11 and 14 |
| CPU | 32-bit ARM (armeabi-v7a) or 64-bit ARM (arm64-v8a) | Both are in every APK |
| USB | USB host (OTG) | The interface needs a **powered hub** |
| Storage | ~10 MB per minute of decoded audio | Used by the PCM cache (bounded, oldest evicted first) plus any tracks kept offline |

Devices it has run on: Samsung Galaxy Tab A 10.1 (SM-T510, Android 11) and
onn 12 Tablet Pro (Android 14).

### Audio hardware (one of)

- **Native Instruments Audio 8 DJ**: the main target. TurnTablet has its own
  USB driver for it (Android has none), so 4 inputs and 4 outputs work.
  Connect it through a **powered USB hub**. If it does not show up, the cause
  is almost always power, not software.
- **Pioneer DJM mixer as the audio interface**: DJM-250MK2, 450, 750,
  750MK2, 850, 900NXS2, A9 and V10 are recognised. Deck audio goes to the
  mixer's USB channels and timecode comes back from them.
- **Any class-compliant USB interface or the tablet's own audio**
  (Setup → Android audio): stereo only. Fine for an internal-mixer
  controller setup or for trying the app without hardware.

### Control

- **Timecode vinyl or CD**: Serato 2nd Edition (side A/B), Serato CD,
  Traktor Scratch (A/B), MixVibes V2 and 7", Pioneer rekordbox DVS (A/B).
- **USB MIDI controllers** (optional): Pioneer DDJ-style controllers drive
  the decks, and in Internal mixer mode the mixer.

### Music

- **Local files**: MP3, M4A/AAC, FLAC, WAV, AIFF, OGG, Opus, WMA, MP4 audio,
  from any folder Android's file picker can open (internal storage, SD card,
  USB stick).
- **rekordbox USB sticks**: reads `export.pdb` with beat grids, hot cues,
  memory cues, playlists, comments, ratings and labels.
- **Plex Media Server** (optional): a Plex account, and the server on the
  same network or reachable over Tailscale.

## Install

1. On the tablet, download `TurnTablet-<version>.apk` from the
   [Releases page](../../releases/latest) and open it. Allow installing from
   unknown sources when Android asks.
2. Or from a computer: `adb install -r TurnTablet-<version>.apk`.

**Updating over an existing install.** Android only installs an update
signed with the same key as the copy already on the tablet. If it says
"App not installed" or reports a signature mismatch, **do not uninstall to get
past it**: uninstalling deletes the library (crates, cues, tags, grids).
First run Setup → **Library backup → Export**, then use a build signed with
your key (see [Building from source](#building-from-source)).

## Quick start

1. Plug the Audio 8 DJ into a powered hub and the hub into the tablet. Open
   **SETUP** and tap the interface under *Native Instruments interface*. Grant
   USB permission. It reconnects by itself next time.
2. **Control record**: pick the record and side you actually play, e.g.
   *Serato 2nd Ed., side A*.
3. **Phono-level input**: on only if the turntables are wired straight in
   with no preamp. Through the Audio 8's own phono inputs, leave it off.
4. **Channel routing**: by default deck 1 listens on inputs 1/2 and plays out
   1/2, deck 2 on 3/4. Change it to match your cabling.
5. **LIBRARY** → **+ Folder** to add your music (or **Link Plex**, or
   **+ rekordbox USB**), then **ANALYSE** to build waveforms and beat grids.
6. Load a track onto a deck, drop the needle, play.

## Features

### Decks and playback

- **ABS / REL / INT modes.** ABS: needle position is track position, needle
  drops work. REL: only speed follows the record, so skips do not throw you.
  INT: the record is ignored and the deck plays on its own.
- **Scratching, needle drops and reverse** with the platter.
- **Hot cues**: tap to jump, hold to set, hold again to clear. Saved per
  track and shown on the waveforms.
- **Memory cues and saved loops**, imported from rekordbox and exported back.
- **Loops**: auto loops of 1/2/4/8/16 beats snapped to the grid, plus manual
  loop IN/OUT.
- **Beat jump**, **quantize** for cues and loops, and **slip mode** (the
  track keeps running underneath a loop or scratch and picks up where it
  would have been).
- **Master tempo (key lock)** per deck: High quality or Light (less CPU).
- **Needle-drop cue zones** (REL): drop the needle in a zone of the record to
  jump to that hot cue.
- **Instant doubles**: copy what one deck is playing onto the other, in sync.
- **Fine speed**: per-deck ±0.1% nudge.
- **Preview (PFL)**: audition a track from the library on a spare output pair.
- **Set recorder**: record your mix from an input pair or the internal master.
- **Timecode scope** next to each deck: a clean circle is a healthy signal,
  a flat line a dead channel, a small blob a low level, a fuzzy ring a dirty
  stylus. **Input attenuation and gain** per deck for hot or quiet signals.

### Waveforms and beat grids

- Three-band colour **scrolling waveforms** and a whole-track **overview**;
  drag either to move through the track.
- **Automatic BPM and beat-grid analysis**, plus **tap tempo**, setting the
  "1" by hand, a two-step grid (tap 1.1 then 2.1) and grid nudging with a
  live preview.
- **Musical key** detection and display (Camelot or classic notation).

### Library

- **Browse** by tracks, artists, albums, labels, genres, playlists,
  collections and history, with sorting by artist, title, BPM, key, energy,
  album or date added, and an A–Z jump bar for long lists.
- **Search** matches every word across title, artist, album, label, genre and
  tags. Special terms: `key:8A`, `key:match` (keys that mix with the playing
  deck), `e:4` / `e:3+` (energy), `cue:y` / `cue:n` (has hot cues).
- **Harmonic key matching** highlights tracks that mix with what is playing.
- **Sources**: each folder, stick and Plex server is its own tab, so a
  friend's USB stick never mixes into your own music, and removing it takes
  only its tracks.
- **Crates**: create, rename, colour, nest in folders (`House / Deep`), move
  tracks between them, multi-select and file many at once, with undo.
- **Smart crates**: save a search and re-run it as a crate.
- **Unsorted view**: tracks not in any crate yet.
- **Sort mode**: audition a queue track by track and file each into crates
  with big buttons, also from a MIDI controller.
- **Tags and energy (0–5)** on tracks, with a tag list to filter by.
- **Played history**: tracks played 30 s or more are logged per session and
  dimmed in the library.
- **Album art**, read from file tags (and fetched from Plex for Plex tracks).
- **Purge missing** drops tracks whose file is gone, but never touches a
  source that is simply unplugged.

### Plex

- Link an account with Plex's code sign-in (type four characters at
  plex.tv/link; no password on the tablet).
- The server's music library is mirrored: tracks, artists, albums, labels,
  playlists (kept in their order) and collections.
- Audio is the original file, fetched when a track is loaded and decoded
  before play, so nothing streams while a deck is playing.
- **Keep offline**: download the tracks in view (and analyse them) to play
  where the server cannot be reached. **On tablet** shows only what is
  available offline. Works for rekordbox-stick tracks too.
- Optional server address for **Tailscale** (plex.tv does not advertise
  tailnet addresses).

### rekordbox

- **Import** a rekordbox USB stick: tracks, playlists as crates, beat grids,
  hot cues, memory cues and loops, comments, ratings and labels.
- **Export** crates to a FAT32/exFAT stick as a rekordbox library that CDJs
  can play with no laptop: playlists and folders, waveforms, beat grids, hot
  cues, tags (as comments), energy (as rating) and crate colours. Re-export
  updates the stick.

### Mixer and controllers

- **Separate outputs (DVS)** mode: each deck on its own output pair, no
  mixing at all.
- **Internal mixer** mode for controller-only setups: per channel trim,
  3-band EQ with kill, fader, cue and crossfader assign; crossfader with
  smooth or cut curve; master with a soft clipper; cue bus on outputs 3/4
  with a cue/master blend.
- **USB MIDI controllers** drive transport, cues, loops, pitch, the mixer and
  sort mode.

### Safety of your library

- **Automatic backup** to a folder you choose (hourly at most, only when the
  library changed), and a snapshot before every app upgrade.
- Manual **export / import** of crates, tags, energy, cues and grids
  (Setup → Library backup), plus CSV export.
- Settings, the open library view, scroll position and the last audio
  interface are all remembered across restarts.

### Appearance

- Warm dark theme (default), light theme, or follow the system. Text meets
  WCAG AA contrast in both themes.
- **MIX** view (stacked decks with tabbed controls) and **LIBRARY** view, with
  a now-playing strip so you are never browsing blind.

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Audio 8 DJ not listed in Setup | Not enough USB power: use a powered hub. Replug it, then reopen Setup. |
| "App not installed" on update | Signature mismatch with the installed copy. Do **not** uninstall (it wipes the library); export a backup and use a build signed with the same key. Old 32-bit tablets also need an APK with armeabi-v7a (every release has it). |
| Deck says "not locked" | Wrong control record or side selected, phono-level setting wrong for your wiring, or swapped L/R (Setup → swap). Check the scope. |
| Library briefly shows "Loading library…" | A large library is being read; it fills in when the query finishes. |
| Plex tracks will not load away from home | Keep them offline first, or set the server's Tailscale address in the Plex sheet. |

Logs: `adb logcat -s TurnTablet:*` (everything the app logs uses that tag).

## Building from source

Requirements: Android SDK platform 37, NDK 27.3, CMake 4.1, JDK 17+.

```bash
./gradlew :app:assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. Release builds are signed
with the debug keystore, which is fine for sideloading. To update an existing
install, build with the **same keystore** as the installed copy.

**Without Android Studio** (Linux, CI, a cloud session):

```bash
bash tools/cloud-build.sh            # installs JDK/SDK/NDK if missing, builds, signs
bash tools/cloud-build.sh --commit   # ...and commits dist/TurnTablet.apk + BUILD_INFO.txt
```

Set `TURNTABLET_KEYSTORE_B64` (the keystore, base64 on one line) so the APK
installs over the existing app; `dist/BUILD_INFO.txt` says whether it does.
It needs network access to `dl.google.com`, `maven.google.com`,
`services.gradle.org` and Maven Central.

**Publishing a release** (GitHub Actions, `.github/workflows/release.yml`):
push a tag such as `v0.46.0`, or run *Release APK* from the Actions tab. It
builds with `tools/cloud-build.sh`, signs with the repository secret
`TURNTABLET_KEYSTORE_B64`, and attaches `TurnTablet-<version>.apk` to a new
release. If the secret is missing or holds a different key, the run fails and
nothing is published.

Tests: `./gradlew :app:testDebugUnitTest` (JVM parser tests); native host
tests are under `app/src/test/cpp/`.

## Project layout

```
app/src/main/cpp/
  timecode.{h,cpp}   control-record decoding (derived from xwax)
  player.{h,cpp}     one deck: tracking, interpolation, cues, loops
  engine.{h,cpp}     decks, routing, internal mixer, device
  caiaq.{h,cpp}      userspace NI Audio 8 DJ USB driver
  pioneer_djm.*      Pioneer DJM mixers as audio interfaces
  aaudio_device.*    Android audio backend
  analysis.cpp       BPM, beat grid, three-band waveform
  track.{h,cpp}      mmap'd PCM cache
app/src/main/java/com/turntablet/dvs/
  DjViewModel.kt     app state; load, analyse, library orchestration
  data/              library database, Plex, rekordbox import/export, backup
  control/           USB MIDI controller support
  ui/                Jetpack Compose UI
docs/DESIGN.md       design decisions, measurements, driver notes
backlog/             tickets and the backlog index
tools/               build, ship, tablet and measurement helpers
```

## Licence

GPL-3. The timecode decoder is derived from [xwax](https://xwax.org/) by
Mark Hills (GPL-3); the caiaq USB protocol is from the Linux kernel's
`snd-usb-caiaq` by Daniel Mack and Karsten Wiese (GPL-2). MP3 and FLAC
decoding uses David Reid's [dr_libs](https://github.com/mackron/dr_libs)
(`dr_mp3`, `dr_flac`; public domain / MIT-0), vendored in
`app/src/main/cpp/third_party/`. Pioneer DJM support follows the Linux
kernel's `snd-usb-audio` DJM tables.
