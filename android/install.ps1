param(
    [string]$Serial = "",
    [string]$Apk = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
if (-not $Apk) { $Apk = Join-Path $root "build\zhiti-debug.apk" }
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }

$adb = "adb"
if ($env:ANDROID_SDK_ROOT) {
    $candidate = Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe"
    if (Test-Path $candidate) { $adb = $candidate }
}

if (-not $Serial) {
    $lines = & $adb devices
    $device = $lines | Select-Object -Skip 1 | Where-Object { $_ -match "\tdevice$" } | Select-Object -First 1
    if (-not $device) { throw "No Android device connected." }
    $Serial = ($device -split "\t")[0]
}

& $adb -s $Serial install -r $Apk
if ($LASTEXITCODE -ne 0) { throw "adb install failed" }
& $adb -s $Serial shell am force-stop com.zhiti.roleplay
& $adb -s $Serial shell am start -n com.zhiti.roleplay/.MainActivity
Write-Host "Installed on $Serial"
