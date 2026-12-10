# Publishes a new app version for the in-app updater:
#   1. builds the APK (version from AndroidManifest.xml; bump versionCode first)
#   2. uploads it as a GitHub Release asset (needs `gh` logged in to the repo owner)
#   3. writes docs/version.json (code, name, url, sha256, size, notes) and pushes it
# Phones check docs/version.json, so the release must exist before version.json points at it.
# Usage: .\release.ps1 -Notes "ระบบติดตามกลุ่ม", "วิดเจ็ตติดตาม"      (-DryRun = build + write nothing remote)
param(
    [string[]]$Notes = @(),
    [string]$Repo = "needsleepzgroups/roblox-intel",
    [string]$Sdk = "E:\android-sdk",
    [string]$Work = "E:\RobloxIntel",
    [switch]$DryRun
)
$ErrorActionPreference = "Stop"
$here = $PSScriptRoot
$root = Split-Path $here
$aapt = Join-Path $Sdk "build-tools\34.0.0\aapt.exe"

& "$here\build.ps1" -Sdk $Sdk -Work $Work | Out-Host
$apk = Join-Path $Work "build\RobloxIntel.apk"
$badge = (& $aapt dump badging $apk | Select-String "^package").Line
$code = [int]([regex]::Match($badge, "versionCode='(\d+)'").Groups[1].Value)
$name = [regex]::Match($badge, "versionName='([^']+)'").Groups[1].Value
$current = Join-Path $root "docs\version.json"
if (Test-Path $current) {
    $live = Get-Content $current -Raw -Encoding utf8 | ConvertFrom-Json
    if ($code -le [int]$live.code) { throw "versionCode $code is not above the published $($live.code): bump it in AndroidManifest.xml" }
}

$relDir = Join-Path $Work "release"
New-Item -ItemType Directory -Force $relDir | Out-Null
$file = "RobloxIntel-$name.apk"
$out = Join-Path $relDir $file
Copy-Item $apk $out -Force
$sha = (Get-FileHash $out -Algorithm SHA256).Hash.ToLower()
$size = (Get-Item $out).Length
$tag = "v$name"
$url = "https://github.com/$Repo/releases/download/$tag/$file"
Write-Host "built $file  code=$code  sha256=$sha  size=$size"

$version = [ordered]@{
    code   = $code
    name   = $name
    url    = $url
    sha256 = $sha
    size   = $size
    date   = (Get-Date -Format "yyyy-MM-dd")
    notes  = @($Notes)
}
$json = $version | ConvertTo-Json -Depth 3
if ($DryRun) { Write-Host "dry run, version.json would be:`n$json"; return }

# push the source first so the release tag points at the code it was built from
git -C $root pull --rebase
if ($LASTEXITCODE) { throw "git pull --rebase failed" }
git -C $root push
if ($LASTEXITCODE) { throw "git push failed" }
$head = (git -C $root rev-parse HEAD).Trim()
$body = if ($Notes.Count) { ($Notes | ForEach-Object { "- $_" }) -join "`n" } else { "Roblox Intel $name" }
& gh release create $tag $out --repo $Repo --target $head --title "Roblox Intel $name" --notes $body
if ($LASTEXITCODE) { throw "gh release create failed" }

[IO.File]::WriteAllText($current, $json + "`n", [Text.UTF8Encoding]::new($false))
git -C $root add docs/version.json
git -C $root commit -m "Release $name (versionCode $code)" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
if ($LASTEXITCODE) { throw "git commit failed" }
git -C $root pull --rebase          # the hourly data bot pushes to main too
if ($LASTEXITCODE) { throw "git pull --rebase failed" }
git -C $root push
if ($LASTEXITCODE) { throw "git push failed" }
Write-Host "released ${name}: phones pick it up on their next check (app launch or every 6 h)"
