#!/usr/bin/env bash
# Builds the release APK on a machine with nothing Android installed (a Claude
# Code cloud session, CI, a fresh Linux box) and leaves it in dist/ so it can
# be committed and downloaded straight from GitHub.
#
#   bash tools/cloud-build.sh            build -> dist/TurnTablet.apk + dist/BUILD_INFO.txt
#   bash tools/cloud-build.sh --commit   ...and git-commit those two files
#
# Signing. The tablet only accepts an update signed with the same key as the
# installed app, or it refuses ("App not installed") and the only way round is
# uninstalling, which wipes the library. Give the script that key through ONE of:
#   TURNTABLET_KEYSTORE_B64   the keystore file, base64-encoded on one line
#                             (set it as a secret/env var of the cloud environment)
#   TURNTABLET_KEYSTORE       a path to the keystore file
# Optional: TURNTABLET_KEYSTORE_PASS (default android), TURNTABLET_KEY_ALIAS
# (default androiddebugkey). Without a key the APK is signed with whatever
# debug key Gradle generates, and the script says loudly that it will not
# install over the existing app.
#
# Also works from Git Bash on Windows when ANDROID_HOME and JAVA_HOME point at
# an existing SDK and JDK: nothing is downloaded if the packages are present.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

COMMIT=0
[[ "${1:-}" == "--commit" ]] && COMMIT=1

# SHA-256 of the certificate the app on Adrian's tablet is signed with.
TABLET_CERT="10ca0850ed88a00366a10d689e0a6604e34422928ee138d4f5f92af47aa8b078"

# Exactly what app/build.gradle.kts and its CMake block ask for.
BUILD_TOOLS="36.0.0"
SDK_PACKAGES=("platforms;android-37.0" "build-tools;$BUILD_TOOLS" "ndk;27.3.13750724" "cmake;4.1.2")

say()  { printf '\n==> %s\n' "$*"; }
warn() { printf '\n!!! %s\n' "$*" >&2; }
die()  { printf '\nBUILD FAILED: %s\n' "$*" >&2; exit 1; }

as_root() {
    if [[ $(id -u) -eq 0 ]]; then "$@"
    elif command -v sudo >/dev/null; then sudo "$@"
    else return 1; fi
}

# ---- JDK 17+ ----------------------------------------------------------------
java_major() {
    "$1" -version 2>&1 | awk -F'"' '/version/ { split($2, v, "."); print (v[1] == "1" ? v[2] : v[1]); exit }'
}

find_java() {
    local cand
    for cand in "${JAVA_HOME:+$JAVA_HOME/bin/java}" "$(command -v java 2>/dev/null || true)"; do
        [[ -n "$cand" && -x "$cand" ]] || continue
        if [[ "$(java_major "$cand")" -ge 17 ]]; then
            JAVA_BIN="$cand"
            return 0
        fi
    done
    return 1
}

say "Checking for JDK 17+"
if ! find_java; then
    if command -v apt-get >/dev/null; then
        say "Installing OpenJDK 17"
        as_root apt-get update -qq && as_root apt-get install -y -qq openjdk-17-jdk-headless >/dev/null \
            || die "could not install a JDK; install JDK 17 or newer and set JAVA_HOME"
        find_java || die "JDK installed but not found; set JAVA_HOME"
    else
        die "no JDK 17+ found; install one and set JAVA_HOME"
    fi
fi
JAVA_HOME="$(cd "$(dirname "$JAVA_BIN")/.." && pwd)"
export JAVA_HOME
echo "    java: $JAVA_BIN ($(java_major "$JAVA_BIN"))"

# ---- Android SDK --------------------------------------------------------------
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"

pkg_dir() { echo "$SDK/${1//;//}"; }

missing=()
for p in "${SDK_PACKAGES[@]}"; do
    [[ -d "$(pkg_dir "$p")" ]] || missing+=("$p")
done

unzip_to() {  # unzip_to <zip> <dir>
    if command -v unzip >/dev/null; then unzip -q -o "$1" -d "$2"
    elif command -v python3 >/dev/null; then python3 -m zipfile -e "$1" "$2"
    else (cd "$2" && "$JAVA_HOME/bin/jar" xf "$1"); fi
}

if [[ ${#missing[@]} -gt 0 ]]; then
    say "Installing Android SDK packages into $SDK: ${missing[*]}"
    SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
    if [[ ! -x "$SDKMANAGER" ]]; then
        mkdir -p "$SDK/cmdline-tools"
        tmp="$(mktemp -d)"
        got=0
        # Newest first; an older sdkmanager still installs current packages.
        for build in 13114758 12266719 11076708; do
            url="https://dl.google.com/android/repository/commandlinetools-linux-${build}_latest.zip"
            if curl -fsSL --retry 3 -o "$tmp/clt.zip" "$url"; then got=1; break; fi
        done
        [[ $got -eq 1 ]] || die "could not download the Android command-line tools from dl.google.com (network allowlist?)"
        unzip_to "$tmp/clt.zip" "$tmp"
        rm -rf "$SDK/cmdline-tools/latest"
        mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
        chmod +x "$SDK/cmdline-tools/latest/bin/"*
        rm -rf "$tmp"
    fi
    yes 2>/dev/null | "$SDKMANAGER" --sdk_root="$SDK" --licenses >/dev/null || true
    "$SDKMANAGER" --sdk_root="$SDK" "${missing[@]}" >/dev/null \
        || die "sdkmanager could not install: ${missing[*]}"
fi
for p in "${SDK_PACKAGES[@]}"; do
    [[ -d "$(pkg_dir "$p")" ]] || die "SDK package still missing: $p"
done
echo "    sdk: $SDK"

# ---- build ----------------------------------------------------------------------
say "Building :app:assembleRelease (first run downloads Gradle and dependencies)"
mkdir -p build
LOG="build/cloud-build.log"
if ! bash ./gradlew --no-daemon --console=plain :app:assembleRelease >"$LOG" 2>&1; then
    grep -E "^e: |error:|FAILED|What went wrong" -A3 "$LOG" | head -40 >&2 || true
    tail -20 "$LOG" >&2
    die "Gradle build failed (full log: $LOG)"
fi
APK_IN="app/build/outputs/apk/release/app-release.apk"
[[ -f "$APK_IN" ]] || die "build finished but $APK_IN is missing"

# The SM-T510 is 32-bit only; an APK without armeabi-v7a will not install.
list_zip() {
    if command -v unzip >/dev/null; then unzip -l "$1"
    elif command -v python3 >/dev/null; then python3 -m zipfile -l "$1"
    else "$JAVA_HOME/bin/jar" tf "$1"; fi
}
# Listed into a variable first: `grep -q` stops reading early, the lister then
# dies of SIGPIPE, and pipefail turns that into a false failure.
LISTING="$(list_zip "$APK_IN")"
[[ "$LISTING" == *"lib/armeabi-v7a/libturntable.so"* ]] \
    || die "APK has no armeabi-v7a native library; the tablet cannot install it"

# ---- signing ----------------------------------------------------------------------
mkdir -p dist
OUT="dist/TurnTablet.apk"
cp "$APK_IN" "$OUT"
APKSIGNER=("$JAVA_BIN" -jar "$SDK/build-tools/$BUILD_TOOLS/lib/apksigner.jar")

KS=""
cleanup() { [[ -n "${KS_TMP:-}" ]] && rm -f "$KS_TMP"; }
trap cleanup EXIT
if [[ -n "${TURNTABLET_KEYSTORE_B64:-}" ]]; then
    KS_TMP="$(mktemp)"
    printf '%s' "$TURNTABLET_KEYSTORE_B64" | tr -d ' \r\n' | base64 -d >"$KS_TMP" \
        || die "TURNTABLET_KEYSTORE_B64 is not valid base64"
    KS="$KS_TMP"
elif [[ -n "${TURNTABLET_KEYSTORE:-}" ]]; then
    [[ -f "$TURNTABLET_KEYSTORE" ]] || die "TURNTABLET_KEYSTORE does not exist: $TURNTABLET_KEYSTORE"
    KS="$TURNTABLET_KEYSTORE"
fi

if [[ -n "$KS" ]]; then
    say "Signing with the supplied keystore"
    PASS="${TURNTABLET_KEYSTORE_PASS:-android}"
    # No v4 signature: it is a separate .idsig file, only used for streamed
    # adb installs, and would litter dist/.
    "${APKSIGNER[@]}" sign --v4-signing-enabled false --ks "$KS" --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
        --ks-key-alias "${TURNTABLET_KEY_ALIAS:-androiddebugkey}" "$OUT" 2>/dev/null \
        || die "apksigner could not sign with the supplied keystore (wrong password or alias?)"
fi

CERT="$("${APKSIGNER[@]}" verify --print-certs "$OUT" 2>/dev/null \
    | awk -F': ' '/certificate SHA-256 digest/ { print $2; exit }')"
[[ -n "$CERT" ]] || die "could not read the APK's signing certificate"
if [[ "$CERT" == "$TABLET_CERT" ]]; then
    MATCH="yes - installs over the app on the tablet"
else
    MATCH="NO - signed with a different key; the tablet will refuse it as an update"
    warn "APK is NOT signed with the tablet's key. Set TURNTABLET_KEYSTORE_B64 (see the top of this script)."
fi

# ---- record what was built --------------------------------------------------------
VERSION="$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -1)"
CODE="$(sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts | head -1)"
REV="$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
git diff --quiet HEAD -- app 2>/dev/null || REV="$REV+uncommitted"
BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)"
cat >dist/BUILD_INFO.txt <<EOF
TurnTablet $VERSION (versionCode $CODE)
Built:        $(date -u '+%Y-%m-%d %H:%M UTC')
From commit:  $REV on $BRANCH
APK SHA-256:  $(sha256sum "$OUT" 2>/dev/null | cut -d' ' -f1)
Signing cert: $CERT
Tablet key:   $MATCH

Install: download TurnTablet.apk on the tablet (GitHub -> dist/ -> TurnTablet.apk ->
"View raw" / download) and open it, or from a PC: adb install -r TurnTablet.apk
EOF

say "Done: $OUT ($(du -h "$OUT" | cut -f1)), version $VERSION, from $REV"
echo "    tablet key: $MATCH"

if [[ $COMMIT -eq 1 ]]; then
    git add -f "$OUT" dist/BUILD_INFO.txt
    git commit -q -m "Build APK $VERSION from $REV" -m "Signing: $MATCH" \
        && say "Committed dist/ - push to publish it"
fi
