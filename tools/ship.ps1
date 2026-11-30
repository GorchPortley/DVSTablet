# Ship a release build: bump version, build, check the ABI, deliver to Dropbox.
#   tools\ship.ps1 [-Install] [-NoBump]
# Never overwrites a file in the Dropbox folder: if TurnTablet-0.<minor>.apk (or
# its README) already exists, the version is bumped again until it is free.
# -DropboxDir only exists so the script can be tested against a scratch folder.
param(
    [switch]$Install,
    [switch]$NoBump,
    [string]$DropboxDir = 'C:\Users\Adrian\Dropbox'
)

# Do not set $ErrorActionPreference = 'Stop' here: build.ps1 inherits it and
# its `2>&1` on gradle would turn harmless stderr lines into fatal errors.

$root       = (Resolve-Path "$PSScriptRoot\..").Path
$gradleFile = Join-Path $root 'app\build.gradle.kts'
$shippedLog = Join-Path $root 'backlog\SHIPPED.md'
$readme     = Join-Path $root 'README.md'
$apk        = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$utf8       = New-Object System.Text.UTF8Encoding($false)

$script:origGradle = $null
$script:wroteGradle = $false

function Stop-Ship([string]$msg) {
    Write-Host "SHIP FAILED: $msg" -ForegroundColor Red
    if ($script:wroteGradle) {
        [System.IO.File]::WriteAllText($gradleFile, $script:origGradle, $utf8)
        Write-Host 'Restored app\build.gradle.kts to its previous version.'
    }
    exit 1
}

if (-not (Test-Path -LiteralPath $DropboxDir -PathType Container)) {
    Stop-Ship "Dropbox folder not found: $DropboxDir"
}
if (-not (Test-Path -LiteralPath $readme)) { Stop-Ship "README.md not found at $readme" }

# 1. Work out the version (and bump it unless -NoBump).
$gradleText = [System.IO.File]::ReadAllText($gradleFile)
$script:origGradle = $gradleText
$mCode = [regex]::Match($gradleText, 'versionCode\s*=\s*(\d+)')
$mName = [regex]::Match($gradleText, 'versionName\s*=\s*"0\.(\d+)\.0"')
if (-not $mCode.Success -or -not $mName.Success) {
    Stop-Ship 'could not find versionCode / versionName "0.<minor>.0" in app\build.gradle.kts'
}
$origCode = [int]$mCode.Groups[1].Value
$origMinor = [int]$mName.Groups[1].Value
$code = $origCode
$minor = $origMinor
if (-not $NoBump) { $code++; $minor++ }

function Get-Targets([int]$m) {
    @{
        Apk    = Join-Path $DropboxDir "TurnTablet-0.$m.apk"
        Readme = Join-Path $DropboxDir "TurnTablet-0.$m-README.md"
    }
}
while ($true) {
    $t = Get-Targets $minor
    if (-not ((Test-Path -LiteralPath $t.Apk) -or (Test-Path -LiteralPath $t.Readme))) { break }
    Write-Host "TurnTablet-0.$minor is already in $DropboxDir - bumping to 0.$($minor + 1)"
    $code++
    $minor++
}
$dstApk = $t.Apk
$dstReadme = $t.Readme

if ($code -ne $origCode -or $minor -ne $origMinor) {
    $gradleText = ([regex]'(?<=versionCode\s*=\s*)\d+').Replace($gradleText, "$code", 1)
    $gradleText = ([regex]'(?<=versionName\s*=\s*"0\.)\d+(?=\.0")').Replace($gradleText, "$minor", 1)
    [System.IO.File]::WriteAllText($gradleFile, $gradleText, $utf8)
    $script:wroteGradle = $true
    Write-Host "Version bumped: 0.$origMinor ($origCode) -> 0.$minor ($code)"
} else {
    Write-Host "Version unchanged (-NoBump): 0.$minor ($code)"
}

# 2. Build.
& "$PSScriptRoot\build.ps1" -Variant release
$buildExit = $LASTEXITCODE
if ($buildExit -ne 0) { Stop-Ship "release build failed (exit code $buildExit)" }
if (-not (Test-Path -LiteralPath $apk)) { Stop-Ship "build reported success but $apk is missing" }

# Soft check: the APK gradle just wrote must carry the version we are about to name it.
$metaFile = Join-Path (Split-Path $apk) 'output-metadata.json'
if (Test-Path -LiteralPath $metaFile) {
    try {
        $meta = Get-Content -LiteralPath $metaFile -Raw | ConvertFrom-Json
        $el = $meta.elements | Select-Object -First 1
        if ($el -and ([int]$el.versionCode -ne $code -or $el.versionName -ne "0.$minor.0")) {
            Stop-Ship "built APK is $($el.versionName) ($($el.versionCode)), expected 0.$minor.0 ($code)"
        }
    } catch {
        Write-Host "Note: could not read output-metadata.json, skipping version cross-check."
    }
}

# 3. The tablet is 32-bit only: the APK must carry the armeabi-v7a library.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $hasV7 = $null -ne ($zip.Entries | Where-Object { $_.FullName -eq 'lib/armeabi-v7a/libturntable.so' } | Select-Object -First 1)
} finally {
    $zip.Dispose()
}
if (-not $hasV7) { Stop-Ship 'APK has no armeabi-v7a library - the tablet is 32-bit only' }
Write-Host 'ABI check OK: lib/armeabi-v7a/libturntable.so present'

# 4. Deliver. Copy-Item without -Force; the loop above guarantees the names are free.
try {
    Copy-Item -LiteralPath $apk -Destination $dstApk -ErrorAction Stop
    Copy-Item -LiteralPath $readme -Destination $dstReadme -ErrorAction Stop
} catch {
    Stop-Ship "copy to $DropboxDir failed: $($_.Exception.Message)"
}

# 5. Log it. The agent running /ship fills in ticket IDs and hardware tests afterwards.
$date = Get-Date -Format 'yyyy-MM-dd'
$logText = [System.IO.File]::ReadAllText($shippedLog)
$nl = if ($logText.Contains("`r`n")) { "`r`n" } else { "`n" }
$prefix = if ($logText.Length -gt 0 -and -not $logText.EndsWith("`n")) { $nl } else { '' }
[System.IO.File]::AppendAllText($shippedLog, "$prefix- 0.$minor ($date):$nl", $utf8)

# 6. Optional install. A failure here is reported but does not fail the ship.
if ($Install) {
    $adb = 'C:\Users\adria\AppData\Local\Android\Sdk\platform-tools\adb.exe'
    $usbSerial = '6000387K2475002305'
    $wifiSerial = '192.168.0.58:5555'
    try {
        if (-not (Test-Path -LiteralPath $adb)) { throw "adb not found at $adb" }
        $devices = & $adb devices
        if ($devices | Select-String -Pattern "^$usbSerial\s+device") {
            $serial = $usbSerial
        } else {
            & $adb connect $wifiSerial | Out-Host
            $serial = $wifiSerial
        }
        $result = & $adb -s $serial install -r $apk
        $result | Out-Host
        if ($LASTEXITCODE -ne 0 -or -not ($result | Select-String -Pattern 'Success')) {
            throw "adb install -r on $serial did not report Success"
        }
        Write-Host "Installed on $serial"
    } catch {
        Write-Host "INSTALL FAILED (ship itself succeeded): $($_.Exception.Message)" -ForegroundColor Yellow
    }
}

# 7. Summary.
$sizeMb = [math]::Round((Get-Item -LiteralPath $dstApk).Length / 1MB, 2)
Write-Host ''
Write-Host "Shipped version : 0.$minor (versionCode $code)"
Write-Host "Dropbox APK     : $dstApk ($sizeMb MB)"
Write-Host "Dropbox README  : $dstReadme"
exit 0
