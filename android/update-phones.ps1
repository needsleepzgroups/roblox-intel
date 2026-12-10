# Installs the newest Roblox Intel on every phone connected over USB (adb), skipping phones that already have it.
# Works even where Google Play Protect blocks the in-app updater.
# Source: the published docs/version.json + its GitHub Release APK (SHA-256 checked), or -Apk <file> for a local build.
# Usage: .\update-phones.ps1            .\update-phones.ps1 -Apk E:\RobloxIntel\build\RobloxIntel.apk
param(
    [string]$Apk = "",
    [string]$Adb = "F:\Phone\platform-tools\adb.exe",
    [string]$VersionUrl = "https://raw.githubusercontent.com/needsleepzgroups/roblox-intel/main/docs/version.json",
    [string]$Cache = "E:\RobloxIntel\release",
    [switch]$Force
)
$ErrorActionPreference = "Stop"
$pkg = "com.needsleep.robloxintel"
if (-not (Test-Path $Adb)) { throw "adb not found: $Adb" }

if ($Apk) {
    if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
    $aapt = Get-ChildItem "E:\android-sdk\build-tools" -Recurse -Filter aapt.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $aapt) { throw "aapt not found: needed to read the version of $Apk" }
    $badge = (& $aapt.FullName dump badging $Apk | Select-String "^package").Line
    $code = [int]([regex]::Match($badge, "versionCode='(\d+)'").Groups[1].Value)
    $name = [regex]::Match($badge, "versionName='([^']+)'").Groups[1].Value
} else {
    $v = Invoke-RestMethod "$VersionUrl`?t=$([DateTimeOffset]::UtcNow.ToUnixTimeSeconds())"
    $code = [int]$v.code; $name = $v.name
    New-Item -ItemType Directory -Force $Cache | Out-Null
    $Apk = Join-Path $Cache "RobloxIntel-$name.apk"
    $ok = (Test-Path $Apk) -and ((Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower() -eq $v.sha256)
    if (-not $ok) {
        Write-Host "downloading $name ..."
        Invoke-WebRequest $v.url -OutFile $Apk -UseBasicParsing
        $sha = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower()
        if ($sha -ne $v.sha256) { Remove-Item $Apk; throw "SHA-256 mismatch: got $sha, version.json says $($v.sha256)" }
    }
}
Write-Host "Roblox Intel $name (code $code): $Apk"

$devices = & $Adb devices | Select-String "^(\S+)\s+device$" | ForEach-Object { $_.Matches[0].Groups[1].Value } |
    Where-Object { $_ -notlike "emulator-*" }
if (-not $devices) { Write-Host "no phone connected (enable USB debugging and accept the prompt on the phone)"; return }

foreach ($s in $devices) {
    $model = (& $Adb -s $s shell getprop ro.product.model).Trim()
    $info = & $Adb -s $s shell dumpsys package $pkg | Select-String "versionCode=(\d+)" | Select-Object -First 1
    $have = if ($info) { [int]$info.Matches[0].Groups[1].Value } else { 0 }
    if ($have -ge $code -and -not $Force) { Write-Host "$model ($s): already $have, skip"; continue }
    $r = (& $Adb -s $s install -r $Apk 2>&1) -join " "
    if ($r -match "Success") {
        # widgets redraw themselves: the app gets MY_PACKAGE_REPLACED after the install
        Write-Host "$model ($s): $have -> $code OK"
    } else {
        Write-Host "$model ($s): FAILED $r"
    }
}
