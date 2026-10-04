---
name: ship
description: Build a release APK of TurnTablet and deliver it to Adrian's Dropbox root as TurnTablet-<version>.apk with a README copy, bumping the version. Use when the user says "ship it", "build me an APK", "put a build in Dropbox", or "/ship".
---

# Ship a build

If `tools/ship.ps1` exists, run it (PowerShell tool) and report what it
printed. Stop there. Otherwise do these steps by hand.

1. **Bump the version** in `app/build.gradle.kts`: `versionCode` +1 and the
   minor part of `versionName` +1 (e.g. `45` / `"0.45.0"` → `46` / `"0.46.0"`).
   Never overwrite an existing Dropbox file — check
   `C:\Users\Adrian\Dropbox\TurnTablet-0.<minor>.apk` does not already exist;
   if it does, bump again.
2. **Build** with the standard build in `CLAUDE.md`. Must say `BUILD SUCCESSFUL`.
3. **Check the ABI** — the tablet is 32-bit only:
   `python -c "import zipfile;print([n for n in zipfile.ZipFile('app/build/outputs/apk/release/app-release.apk').namelist() if n.endswith('libturntable.so')])"`
   must list `lib/armeabi-v7a/libturntable.so`. If it does not, stop.
4. **Deliver**:
   - `app/build/outputs/apk/release/app-release.apk` → `C:\Users\Adrian\Dropbox\TurnTablet-0.<minor>.apk`
   - `README.md` → `C:\Users\Adrian\Dropbox\TurnTablet-0.<minor>-README.md`
   - Debug builds get a `-debug` suffix. Old versions stay; never delete them.
5. **Log it**: append to `backlog/SHIPPED.md`:
   `- 0.<minor> (<date>): <ticket IDs whose status went DONE/NEEDS-HW-TEST since the previous entry>`
   and list the NEEDS-HW-TEST hardware tests beneath it, so Adrian knows what
   to try on the tablet with this build.
6. **Optional install**: only if the user asked. Check `adb devices` (try
   `adb connect 192.168.1.16:5555` first), then `adb install -r <apk>`.
7. Report: version, Dropbox path, APK size, and the tickets to test.
