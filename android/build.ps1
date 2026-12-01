# Builds the  Android APK without Gradle or AGP.
#
# Requires JDK 17 and Android SDK 34.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File android\build.ps1
$ErrorActionPreference = 'Stop'
$root   = Split-Path -Parent $PSScriptRoot
$sdk    = $env:ANDROID_SDK_ROOT
if (-not $sdk) { throw "Set ANDROID_SDK_ROOT to the Android SDK path" }
$bt     = "$sdk\build-tools\34.0.0"
$platform = "$sdk\platforms\android-34\android.jar"
$jdk    = $env:JAVA_HOME
if (-not $jdk) { throw "Set JAVA_HOME to a JDK 17 path" }
$app    = "$root\android\app\src\main"
$build  = "$root\build"
$assets = "$app\assets"
$jni    = "$app\jniLibs\arm64-v8a"

$env:JAVA_HOME = $jdk
New-Item -ItemType Directory -Force -Path $build, "$build\gen", "$build\classes", "$build\dex", $assets, $jni | Out-Null

function Step($msg) { Write-Host ">> $msg" -ForegroundColor Cyan }
function Ok($msg) { Write-Host "   ok: $msg" -ForegroundColor Green }

Step "1/5  payload: classes.dex + assets + jniLibs"

# ---------------------------------------------------------------------------
Step "2/5  aapt2: compile + link resources"
& "$bt\aapt2.exe" compile --dir "$app\res" -o "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link `
    -o "$build\base.apk" `
    -I $platform `
    --manifest "$app\AndroidManifest.xml" `
    -R "$build\res.zip" `
    --java "$build\gen" `
    --min-sdk-version 26 `
    --target-sdk-version 34 `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
Ok "base.apk (resources + manifest)"

# ---------------------------------------------------------------------------
Step "3/5  javac + d8"
$srcs = Get-ChildItem "$app\java" -Recurse -Filter *.java | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' }
$srcs += '"' + "$build/gen/com/zhiti/roleplay/R.java".Replace('\', '/') + '"'
[System.IO.File]::WriteAllLines("$build\sources.txt", $srcs, (New-Object System.Text.UTF8Encoding($false)))

if (Test-Path "$build\classes") { Remove-Item "$build\classes" -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$build\classes" | Out-Null
$jars = @(Get-ChildItem "$app\libs" -Filter *.jar -File -ErrorAction SilentlyContinue)
$cp = $platform
foreach ($j in $jars) { $cp = $cp + ";" + $j.FullName }
& "$jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -nowarn `
    -classpath $cp `
    -d "$build\classes" "@$build\sources.txt"
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Remove-Item "$build\classes.jar" -Force -ErrorAction SilentlyContinue
& "$jdk\bin\jar.exe" cf "$build\classes.jar" -C "$build\classes" .
if (Test-Path "$build\dex") { Remove-Item "$build\dex" -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$build\dex" | Out-Null
$dexIn = @("$build\classes.jar")
foreach ($j in $jars) { $dexIn += $j.FullName }
& "$jdk\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release `
    --min-api 26 --lib $platform --output "$build\dex" @dexIn
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
Ok ("classes.dex {0:N1} MB" -f ((Get-Item "$build\dex\classes.dex").Length / 1MB))

# ---------------------------------------------------------------------------
Step "4/5  package: classes.dex + assets + lib/<abi>/*.so"
Copy-Item "$build\base.apk" "$build\unsigned.apk" -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$build\unsigned.apk", 'Update')
try {
    $entries = @()
    $entries += , @('classes.dex', "$build\dex\classes.dex")
    $rawAssets = $assets
    if (Test-Path $rawAssets) {
        foreach ($f in Get-ChildItem $rawAssets -Recurse -File) {
            $rel = $f.FullName.Substring($rawAssets.Length).TrimStart('\').Replace('\', '/')
            
            $entries += , @("assets/$rel", $f.FullName)
        }
    }    foreach ($f in @(Get-ChildItem $jni -File -ErrorAction SilentlyContinue)) {
        $entries += , @("lib/arm64-v8a/$($f.Name)", $f.FullName)
    }
    foreach ($pair in $entries) {
        $existing = $zip.GetEntry($pair[0])
        if ($existing) { $existing.Delete() }
        $entry = $zip.CreateEntry($pair[0], [System.IO.Compression.CompressionLevel]::NoCompression)
        $entry.LastWriteTime = [DateTimeOffset]::new(2026, 1, 1, 0, 0, 0, [TimeSpan]::Zero)
        $dst = $entry.Open()
        $src = [System.IO.File]::OpenRead($pair[1])
        try { $src.CopyTo($dst) } finally { $src.Dispose(); $dst.Dispose() }
    }
} finally { $zip.Dispose() }
Ok ("unsigned {0:N1} MB" -f ((Get-Item "$build\unsigned.apk").Length / 1MB))

& "$bt\zipalign.exe" -f -p 4 "$build\unsigned.apk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# ---------------------------------------------------------------------------
Step "5/5  sign"
$ks = "$build\debug.keystore"
if (-not (Test-Path $ks)) {
    cmd /c "`"$jdk\bin\keytool.exe`" -genkeypair -keystore `"$ks`" -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname `"CN=Android Debug,O=Android,C=US`" >nul 2>&1"
}
Remove-Item "$build\zhiti-debug.apk" -Force -ErrorAction SilentlyContinue
cmd /c "`"$jdk\bin\java.exe`" -jar `"$bt\lib\apksigner.jar`" sign --ks `"$ks`" --ks-pass pass:android --key-pass pass:android --out `"$build\zhiti-debug.apk`" `"$build\aligned.apk`""
if (-not (Test-Path "$build\zhiti-debug.apk")) { throw "apksigner failed" }

cmd /c "`"$jdk\bin\java.exe`" -jar `"$bt\lib\apksigner.jar`" verify --print-certs `"$build\zhiti-debug.apk`" 2>&1" | Select-Object -First 3
Ok ("APK: {0} ({1:N1} MB)" -f "$build\zhiti-debug.apk", ((Get-Item "$build\zhiti-debug.apk").Length / 1MB))
