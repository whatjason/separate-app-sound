# Separate App Sound

Per-app audio routing for a Xiaomi 18 Pro Max (Snapdragon, HyperOS, Android 17), without root:
chosen apps play on the phone speaker while everything else stays on Bluetooth.

It registers a dynamic `AudioPolicy` with a render mix that matches the chosen apps' UIDs and
points at the built-in speaker. That needs the `MODIFY_AUDIO_ROUTING` permission, which the ADB
shell user (uid 2000) holds, so the routing code always runs as shell: either from a PC over
adb, or on the phone through [Shizuku](https://shizuku.rikka.app/).

On MediaTek phones (tested on a Xiaomi 17T Pro) Android routes correctly, but the audio driver
merges both outputs back onto the speaker while Bluetooth offload is on. Snapdragon keeps them
apart.

## Layout

| Path | What it is |
| --- | --- |
| `src/router/AudioRouting.java` | Shared routing code: policy, registration, per-device volume |
| `src/router/Main.java` | Command-line router, run on the phone with `app_process` |
| `app/` | The Android app: app list, on/off switch, speaker volume slider |
| `app/src/local/appsound/RouterService.java` | Runs as shell under Shizuku and holds the policy |
| `app/libs/shizuku/` | Shizuku client libraries 13.1.5 (Maven Central `dev.rikka.shizuku`) |
| `app/debug.keystore` | Local signing key (password `android`). Updates must be signed with it. |

## Building

Needs JDK 17 and the Android SDK (`platforms;android-34`, `build-tools;34.0.0`) under
`%LOCALAPPDATA%\Android\Sdk`. No Gradle.

```powershell
.\build-app.ps1 -Install   # build the app and install it over USB
.\build.ps1                # build the command-line router and push it to the phone
.\route.ps1 start speaker com.google.android.youtube
.\route.ps1 volume speaker 100
.\route.ps1 stop
```

The scripts use the single phone connected over USB (`adb-target.ps1`).

## Phone setup

- Developer options: USB debugging, **USB debugging (Security settings)**, **Install via USB**.
- `settings put system multi_audio_focus_enabled 1`, then reboot, so apps don't pause each other.
- Shizuku from Google Play, paired with Wireless debugging. Give Separate App Sound access in
  Shizuku, and turn on HyperOS **Autostart** for Separate App Sound.

The **Speaker apps** Quick Settings tile turns routing on or off. A long-press opens a small
phone-speaker volume panel (it also works on the lock screen). While the panel is open, the
volume buttons change the speaker instead of Bluetooth.

After each reboot, turn on Wireless debugging and start Shizuku. The app wakes itself and
restores routing. Wireless debugging can be turned off again once Shizuku is running.
