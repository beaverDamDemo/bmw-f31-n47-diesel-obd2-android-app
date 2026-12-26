<#
  Builds a signed release APK and publishes it as a GitHub Release.
  The app finds it automatically the next time it is opened.

  Usage:
    .\release.ps1 -Version 0.2 -Notes "Added OSM map"
    .\release.ps1 -Version 0.2 -Notes "..." -BuildOnly     # build APK only, no git / GitHub

  Needs: keystore.properties (signing key), GitHub CLI logged in (gh auth login).
#>
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Notes = "",
    [switch]$BuildOnly
)
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if ($Version -notmatch '^\d+(\.\d+)*$') { throw "Version must look like 0.2 or 1.0.3" }
if (-not (Test-Path keystore.properties)) { throw "keystore.properties missing - can't sign the release." }

# --- bump version in gradle.properties ---
$props = Get-Content gradle.properties -Raw
$oldName = [regex]::Match($props, '(?m)^appVersionName=(.*)$').Groups[1].Value.Trim()
$oldCode = [int][regex]::Match($props, '(?m)^appVersionCode=(\d+)').Groups[1].Value
$newCode = $oldCode + 1
$props = $props -replace '(?m)^appVersionName=.*$', "appVersionName=$Version"
$props = $props -replace '(?m)^appVersionCode=\d+', "appVersionCode=$newCode"
[IO.File]::WriteAllText("$PSScriptRoot\gradle.properties", $props)
Write-Host "Version $oldName ($oldCode) -> $Version ($newCode)"

# --- build (Android Studio JDK + Avast-aware truststore on this PC) ---
$jbr = "C:\Program Files\Android\Android Studio\jbr"
if (Test-Path $jbr) { $env:JAVA_HOME = $jbr }
$gradleArgs = @("assembleRelease")
$trust = "$env:USERPROFILE\.android\gradle-cacerts"
if (Test-Path $trust) {
    $gradleArgs += "-Djavax.net.ssl.trustStore=$trust"
    $gradleArgs += "-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8 -Djavax.net.ssl.trustStore=$trust"
}
# Gradle may otherwise pick the Java bundled with VS Code, which has no jlink ("jlink.exe does not exist").
# Point it at a full JDK of the version the project asks for.
$jdkVersion = [regex]::Match((Get-Content gradle\gradle-daemon-jvm.properties -Raw), '(?m)^toolchainVersion=(\d+)').Groups[1].Value
$jdk = Get-ChildItem "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium", "C:\Program Files\Microsoft" -Directory -Filter "jdk-$jdkVersion*" -ErrorAction SilentlyContinue |
    Where-Object { Test-Path "$($_.FullName)\bin\jlink.exe" } | Select-Object -Last 1
if ($jdk) {
    Write-Host "JDK: $($jdk.FullName)"
    $env:RELEASE_JDK = $jdk.FullName
    $gradleArgs += "-Dorg.gradle.java.installations.auto-detect=false"
    $gradleArgs += "-Dorg.gradle.java.installations.fromEnv=RELEASE_JDK"
} else { Write-Warning "No full JDK $jdkVersion found; leaving the choice to Gradle." }
& .\gradlew.bat @gradleArgs
if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }

$apkSrc = "app\build\outputs\apk\release\app-release.apk"
New-Item -ItemType Directory -Force release | Out-Null
$apk = "release\dieselscope-v$Version.apk"
Copy-Item $apkSrc $apk -Force
Write-Host "APK: $apk"
if ($BuildOnly) { return }

# --- commit, tag, push, GitHub release ---
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw "GitHub CLI (gh) not found. Install: winget install GitHub.cli" }
# git writes harmless warnings (e.g. line endings) to stderr; with "Stop" PowerShell 5.1 would
# abort on them. Check the exit code instead.
$ErrorActionPreference = "Continue"
function Invoke-Git { git @args 2>&1 | ForEach-Object { "$_" }; if ($LASTEXITCODE -ne 0) { throw "git $args failed" } }
Invoke-Git add -A
Invoke-Git commit -m "Release v$Version"
Invoke-Git tag "v$Version"
Invoke-Git push
Invoke-Git push origin "v$Version"
if ([string]::IsNullOrWhiteSpace($Notes)) { $Notes = "Version $Version" }
# Notes go through a file: PowerShell 5.1 breaks arguments that contain double quotes.
$notesFile = [IO.Path]::GetTempFileName()
try {
    [IO.File]::WriteAllText($notesFile, $Notes, (New-Object Text.UTF8Encoding $false))
    gh release create "v$Version" $apk --title "v$Version" --notes-file $notesFile
    if ($LASTEXITCODE -ne 0) { throw "gh release create failed" }
} finally { Remove-Item $notesFile -ErrorAction SilentlyContinue }
Write-Host "Published v$Version. Phones get it the next time the app is opened."
