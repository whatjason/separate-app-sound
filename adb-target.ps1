# Dot-sourced by build.ps1 and route.ps1. Points adb at the phone connected over USB, ignoring
# network adb devices (e.g. TVs). Set $env:ANDROID_SERIAL yourself to override.
# adb 37's native Windows USB backend is the one that sees the Xiaomi 18 Pro Max; libusb doesn't.
if (-not $env:ADB_LIBUSB) { $env:ADB_LIBUSB = '0' }
if (-not $env:ANDROID_SERIAL) {
    $usb = @(& adb devices | Select-Object -Skip 1 | ForEach-Object {
            if ($_ -match '^(\S+)\s+device$') { $Matches[1] }
        } | Where-Object { $_ -notmatch ':' -and $_ -notmatch '_adb-tls' })
    if ($usb.Count -eq 1) {
        $env:ANDROID_SERIAL = $usb[0]
    } elseif ($usb.Count -eq 0) {
        throw 'No phone found over USB. Plug it in, turn on USB debugging, and allow this PC on the phone.'
    } else {
        throw "More than one USB device: $($usb -join ', '). Set `$env:ANDROID_SERIAL to the one you want."
    }
}
