# Builds the widget APK with plain SDK tools (aapt2, javac, d8, zipalign, apksigner). No Gradle.
# Usage: .\build.ps1 -DataUrl https://raw.githubusercontent.com/<owner>/<repo>/main/docs/widget.json
param(
    [string]$Sdk = "E:\android-sdk",
    [string]$Work = "E:\RobloxIntel",
    [string]$Platform = "android-34",
    [string]$BuildTools = "34.0.0",
    [string]$DataUrl = "",
    [string]$UpdateUrl = "",          # test builds: point the updater somewhere else
    [int]$VersionCode = 0,            # test builds: override the manifest version
    [string]$VersionName = ""
)
$ErrorActionPreference = "Stop"
if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\keytool.exe")) { $env:JAVA_HOME = "C:\Program Files\Java\jdk-22" }
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$here = $PSScriptRoot
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$jar = Join-Path $Sdk "platforms\$Platform\android.jar"
foreach ($p in $bt, $jar) { if (-not (Test-Path $p)) { throw "Missing SDK component: $p" } }
$out = Join-Path $Work "build"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\res" | Out-Null

# Resources (optionally with the data URL substituted)
Copy-Item "$here\res\*" "$out\res" -Recurse
if ($DataUrl) {
    $sx = "$out\res\values\strings.xml"
    $t = [IO.File]::ReadAllText($sx)
    $t = [regex]::Replace($t, '(<string name="data_url">)[^<]*(</string>)', "`${1}$DataUrl`${2}")
    [IO.File]::WriteAllText($sx, $t, [Text.UTF8Encoding]::new($false))
}
if ($UpdateUrl) {
    $sx = "$out\res\values\strings.xml"
    $t = [IO.File]::ReadAllText($sx)
    $t = [regex]::Replace($t, '(<string name="update_url">)[^<]*(</string>)', "`${1}$UpdateUrl`${2}")
    [IO.File]::WriteAllText($sx, $t, [Text.UTF8Encoding]::new($false))
}
$manifest = "$here\AndroidManifest.xml"
if ($VersionCode -gt 0 -or $VersionName) {   # test builds: override the version without touching the source manifest
    $m = [IO.File]::ReadAllText($manifest)
    if ($VersionCode -gt 0) { $m = [regex]::Replace($m, 'android:versionCode="\d+"', "android:versionCode=""$VersionCode""") }
    if ($VersionName) { $m = [regex]::Replace($m, 'android:versionName="[^"]*"', "android:versionName=""$VersionName""") }
    $manifest = "$out\AndroidManifest.xml"
    [IO.File]::WriteAllText($manifest, $m, [Text.UTF8Encoding]::new($false))
}
& "$bt\aapt2.exe" compile --dir "$out\res" -o "$out\res.zip"; if ($LASTEXITCODE) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link -I $jar --manifest $manifest --java "$out\gen" `
    --min-sdk-version 26 --target-sdk-version 34 -o "$out\app.unaligned.apk" "$out\res.zip"
if ($LASTEXITCODE) { throw "aapt2 link failed" }

# Java -> dex
$srcs = Get-ChildItem "$here\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName
$ErrorActionPreference = "Continue"   # javac prints notes (deprecation) on stderr
& javac --release 11 -encoding UTF-8 -Xlint:-deprecation -classpath $jar -d "$out\classes" @srcs 2>&1 | ForEach-Object { "$_" }
$code = $LASTEXITCODE
$ErrorActionPreference = "Stop"
if ($code) { throw "javac failed" }
$classes = Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName
& "$bt\d8.bat" --lib $jar --min-api 26 --output $out @classes
if ($LASTEXITCODE) { throw "d8 failed" }

# Add dex, align, sign
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\app.unaligned.apk", "Update")
[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\classes.dex", "classes.dex") | Out-Null
$zip.Dispose()
& "$bt\zipalign.exe" -f -p 4 "$out\app.unaligned.apk" "$out\app.aligned.apk"; if ($LASTEXITCODE) { throw "zipalign failed" }
$ks = Join-Path $Work "keystore\release.jks"
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Force (Split-Path $ks) | Out-Null
    $ErrorActionPreference = "Continue"
    & keytool -genkeypair -keystore $ks -alias intel -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass robloxintel -keypass robloxintel -dname "CN=Roblox Intel" 2>$null | Out-Null
    $ErrorActionPreference = "Stop"
    if (-not (Test-Path $ks)) { throw "keytool failed" }
}
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:robloxintel --key-pass pass:robloxintel `
    --out "$out\RobloxIntel.apk" "$out\app.aligned.apk"
if ($LASTEXITCODE) { throw "apksigner failed" }
& "$bt\apksigner.bat" verify "$out\RobloxIntel.apk"; if ($LASTEXITCODE) { throw "verify failed" }
Get-Item "$out\RobloxIntel.apk" | Select-Object FullName, Length, LastWriteTime
