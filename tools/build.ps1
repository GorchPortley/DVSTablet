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
}

exit $exitCode
