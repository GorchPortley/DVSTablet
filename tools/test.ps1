param(
    [switch]$Full
)

# Runs the JVM unit tests (app/src/test). No device needed.

# Set JAVA_HOME if not already set
if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
}

$gradlew = "$PSScriptRoot\..\gradlew.bat"
$projectDir = "$PSScriptRoot\.."

$output = & $gradlew -p $projectDir :app:testDebugUnitTest --console=plain 2>&1

$exitCode = $LASTEXITCODE

# Filter or print output
if ($Full) {
    $output | ForEach-Object { Write-Output $_ }
} else {
    $output | Select-String -Pattern '^e: |error:|warning:.*\.(kt|cpp|h):|FAILED|BUILD ' -ErrorAction SilentlyContinue | Select-Object -First 40
}

# Gradle prints nothing for passing tests, so total up the XML reports.
$resultsDir = "$projectDir\app\build\test-results\testDebugUnitTest"
if (Test-Path $resultsDir) {
    $tests = 0; $failed = 0; $skipped = 0
    Get-ChildItem $resultsDir -Filter 'TEST-*.xml' | ForEach-Object {
        $suite = ([xml](Get-Content $_.FullName)).testsuite
        $tests += [int]$suite.tests
        $failed += [int]$suite.failures + [int]$suite.errors
        $skipped += [int]$suite.skipped
    }
    Write-Output "TESTS: $tests run, $failed failed, $skipped skipped"
}

exit $exitCode
