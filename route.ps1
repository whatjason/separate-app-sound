# Controls the on-phone audio router.
#   .\route.ps1 devices
#   .\route.ps1 start speaker com.google.android.youtube [more.packages ...]
#   .\route.ps1 start bt com.spotify.music
#   .\route.ps1 status
#   .\route.ps1 stop
#   .\route.ps1 volume speaker        (show the speaker's music volume)
#   .\route.ps1 volume speaker 70     (set it to 70%; Bluetooth volume is untouched)
param(
    [Parameter(Mandatory, Position = 0)][ValidateSet('devices', 'start', 'stop', 'status', 'focus-on', 'focus-off', 'volume')][string]$Action,
    [Parameter(Position = 1)][ValidateSet('speaker', 'bt')][string]$Target,
    [Parameter(Position = 2, ValueFromRemainingArguments)][string[]]$Packages
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\adb-target.ps1"
$dex = '/data/local/tmp/approuter.dex'
$log = '/data/local/tmp/approuter.log'
$classpath = "CLASSPATH=$dex"
$launch = "app_process /system/bin --nice-name=approuter router.Main"

function Get-Uid([string]$pkg) {
    $line = & adb shell pm list packages -U $pkg | Where-Object { $_ -match "^package:$([regex]::Escape($pkg)) uid:(\d+)" } | Select-Object -First 1
    if (-not $line) { throw "Package '$pkg' not installed on the phone" }
    [void]($line -match 'uid:(\d+)')
    return $Matches[1]
}

switch ($Action) {
    'devices' { & adb shell "$classpath $launch devices" }
    'volume' {
        if (-not $Target) { throw 'usage: route.ps1 volume speaker|bt [percent]' }
        & adb shell "$classpath app_process /system/bin router.Main volume $Target $($Packages -join ' ')" | Select-Object -Skip 1
    }
    # The live AudioService call is broken for shell on the Android 17 beta (SecurityException while it
    # persists the setting), so write the setting directly; AudioService reads it at boot.
    'focus-on' { & adb shell settings put system multi_audio_focus_enabled 1; Write-Output 'Saved. Takes effect after a reboot.' }
    'focus-off' { & adb shell settings put system multi_audio_focus_enabled 0; Write-Output 'Saved. Takes effect after a reboot.' }
    'stop' {
        & adb shell 'kill -9 $(pidof approuter) 2>/dev/null; sleep 1; pidof approuter || echo stopped'
    }
    'status' {
        & adb shell 'pidof approuter || echo not-running'
        & adb shell cat $log
    }
    'start' {
        if (-not $Target -or -not $Packages) { throw 'usage: route.ps1 start speaker|bt <package> [<package> ...]' }
        $uids = $Packages | ForEach-Object { $u = Get-Uid $_; Write-Output "$_ -> uid $u" | Out-Host; $u }
        & adb shell 'kill -9 $(pidof approuter) 2>/dev/null; true'
        & adb shell "$classpath nohup $launch $Target $($uids -join ' ') > $log 2>&1 < /dev/null &"
        Start-Sleep -Seconds 2
        & adb shell 'pidof approuter || echo NOT-RUNNING'
        & adb shell cat $log
    }
}



