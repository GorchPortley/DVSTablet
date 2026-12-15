# Deobfuscates a release stack trace with R8 retrace (T-080).
#   tools/retrace.ps1 -Mapping dist/mapping-<commit>.txt -Stack crash.txt
# -Stack defaults to stdin; logcat prefixes ("... E AndroidRuntime: ") are stripped.
# build.ps1 keeps each release build's mapping as dist/mapping-<commit>.txt.
param(
    [Parameter(Mandatory = $true)][string]$Mapping,
    [string]$Stack
)

if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
}
# R8 (with its retrace tool) ships inside the Android Gradle Plugin's builder jar.
$jar = Get-ChildItem "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\com.android.tools.build\builder" -Recurse -Filter 'builder-*.jar' |
    Where-Object { $_.Name -notmatch 'sources' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { Write-Error 'No AGP builder jar in the Gradle cache - run a build first.'; exit 1 }

$lines = if ($Stack) { Get-Content $Stack } else { @($input) }
$tmp = New-TemporaryFile
$lines | ForEach-Object { $_ -replace '^.*?AndroidRuntime:\s?', '' } | Set-Content $tmp
& "$env:JAVA_HOME\bin\java.exe" -cp $jar.FullName com.android.tools.r8.retrace.Retrace $Mapping $tmp.FullName
$code = $LASTEXITCODE
Remove-Item $tmp
exit $code
