param(
    [string]$ApkPath = "android-app\app\build\outputs\apk\debug\app-debug.apk",
    [string]$AdbPath = ".\.android-sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
$Package = "com.optimint.sandbox"
$Permissions = @(
    "android.permission.CAMERA",
    "android.permission.RECORD_AUDIO",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_ADVERTISE"
)

& $AdbPath start-server | Out-Null
Start-Sleep -Seconds 2
$deviceLines = & $AdbPath devices | Select-Object -Skip 1 | Where-Object { $_ -match "\tdevice$" }
$serials = @($deviceLines | ForEach-Object { ($_ -split "\s+")[0] })
if ($serials.Count -eq 0) {
    Write-Error "No connected Android devices or emulators found via adb devices."
    exit 1
}

foreach ($serial in $serials) {
    Write-Output "=== Installing on $serial ==="
    & $AdbPath -s $serial install -r $ApkPath
    foreach ($perm in $Permissions) {
        & $AdbPath -s $serial shell pm grant $Package $perm 2>&1 | Out-Null
    }
    & $AdbPath -s $serial logcat -c
    & $AdbPath -s $serial shell am start -n "$Package/.MainActivity"
    Start-Sleep -Seconds 3
    $pidOut = & $AdbPath -s $serial shell pidof $Package
    $errOut = & $AdbPath -s $serial logcat -d -s AndroidRuntime:E OptiMint:*
    Write-Output "PID on ${serial}: $pidOut"
    Write-Output "Logcat AndroidRuntime:E / OptiMint:* on ${serial}:"
    $errOut | Write-Output
}
