param(
    [ValidateSet('release','debug')]
    [string]$Variant = 'release',
    [switch]$Full
)

# Set JAVA_HOME if not already set
if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
}

# Determine task name
$task = if ($Variant -eq 'debug') {
    ':app:assembleDebug'
} else {
    ':app:assembleRelease'
}

# Run gradle
$gradlew = "$PSScriptRoot\..\gradlew.bat"
$projectDir = "$PSScriptRoot\.."

$output = & $gradlew -p $projectDir $task --console=plain 2>&1

$exitCode = $LASTEXITCODE

# Filter or print output
if ($Full) {
    $output | ForEach-Object { Write-Output $_ }
} else {
    $output | Select-String -Pattern '^e: |error:|warning:.*\.(kt|cpp|h):|FAILED|BUILD ' -ErrorAction SilentlyContinue | Select-Object -First 40
}

# If successful, print APK path and size
if ($exitCode -eq 0) {
    $apkPath = "$projectDir\app\build\outputs\apk\$Variant\app-$Variant.apk"
    if (Test-Path $apkPath) {
        $sizeMb = [math]::Round((Get-Item $apkPath).Length / 1MB, 2)
        Write-Output "APK: $apkPath ($sizeMb MB)"
    }
    # T-080: keep the R8 mapping per commit so crash traces can be retraced (tools/retrace.ps1).
    $mapping = "$projectDir\app\build\outputs\mapping\release\mapping.txt"
    if ($Variant -eq 'release' -and (Test-Path $mapping)) {
        $commit = (& git -C $projectDir rev-parse --short HEAD 2>$null)
        if ($commit) {
            New-Item -ItemType Directory -Force "$projectDir\dist" | Out-Null
            Copy-Item $mapping "$projectDir\dist\mapping-$commit.txt" -Force
        }
    }
}

exit $exitCode
