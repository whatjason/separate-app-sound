# Separate App Sound

Play chosen apps on the phone's own speaker while everything else stays on Bluetooth, at the same
time. For Android phones that don't have this built in. No root: it uses
[Shizuku](https://shizuku.rikka.app/).

- Pick the apps that should play on the phone speaker; every other app is left alone.
- Speaker apps and Bluetooth apps don't pause each other. Two apps on the same output still do,
  and calls, alarms and the assistant still pause everything.
- The phone speaker has its own volume slider.
- A Quick Settings tile turns routing on and off. Long-press it for the volume panel.
- Routing keeps running with the app closed.
- The app has no internet permission.

## Will it work on my phone?

It depends on the phone, and the only way to know is to try. Android does the routing, but the
manufacturer's audio driver decides whether two outputs can really play different things at once.

| Phone | Chip | Android | Result |
| --- | --- | --- | --- |
| Xiaomi 18 Pro Max | Snapdragon | 17 (HyperOS) | Works, but on HyperOS 4.0.8.0 opening Control Center's audio output list makes the apps pause each other until you use the app's fix (see [Problems](#problems)) |
| Xiaomi 17T Pro | MediaTek | 17 beta (HyperOS) | Doesn't work: with Bluetooth audio offload on, both apps come out of the phone speaker |

These are the only phones tested so far. If you try another one, please open an issue saying
whether it worked, with the phone model and Android version.

The app installs on Android 12 and later, but it has only been tested on Android 17. It uses
parts of Android that aren't public API, so an Android update can break it.

## Setup

1. Install [Shizuku](https://shizuku.rikka.app/) and start it, following
   [its guide](https://shizuku.rikka.app/guide/setup/). With Wireless debugging you don't need a
   computer.
2. Download the APK from this repo's **Releases** page and install it.
3. Open Separate App Sound and allow access to Shizuku.
4. Tick the apps that should play on the phone speaker.
5. Turn up **Phone speaker volume** in the app. Android keeps a separate volume for each output,
   and the volume buttons normally control only Bluetooth, so the speaker can start out very quiet.
6. Optional: add the **Speaker apps** tile to Quick Settings.

**After every restart of the phone,** start Shizuku again. The app then reconnects and restores
routing by itself, usually within a minute. You can turn Wireless debugging off once Shizuku is
running.

**On Xiaomi phones (HyperOS),** also turn on **Autostart** for Separate App Sound, or it can't
reconnect in the background. Other brands may have similar battery or background limits.

## Problems

- **Both apps come out of the same output.** The phone's audio driver is probably merging them;
  see the table above. The app can't fix that.
- **"Authorized 0 applications" in Shizuku.** Shizuku can show this even when access was given. If
  Separate App Sound says it's connected or shows how many apps are on the speaker, it's fine.
- **On HyperOS, starting one app pauses the other.** Seen on HyperOS 4.0.8.0 after opening the list
  of speakers and TVs from the media card in Control Center. From then on the system's media
  controls pause one app whenever the other starts, apparently because they treat the current audio
  output as a cast device. Tap **Fix apps pausing each other** in the app, then press play again. It
  restarts Xiaomi's cast service (`com.milink.service`), so casting and links to other Xiaomi
  devices may drop for a moment. Restarting the phone also clears it. Opening that list again brings
  the problem back.
- **An app keeps playing over another one.** This can happen if Shizuku stops while something is
  playing. Pause and play the app again.

## How it works

It registers a dynamic `AudioPolicy` with a render mix that matches the chosen apps' UIDs and
points at the built-in speaker. That needs the `MODIFY_AUDIO_ROUTING` permission, which the ADB
shell user (uid 2000) holds, so the routing code runs as shell in a Shizuku user service. It can
also run from a PC over adb, without the app.

While routing is on, the router is also Android's external audio focus policy
(`src/router/FocusManager.java`), with one focus group for speaker apps and one for the rest. When
routing goes off, Android's own focus handling takes over again.

| Path | What it is |
| --- | --- |
| `src/router/AudioRouting.java` | Shared routing code: policy, registration, per-device volume |
| `src/router/FocusManager.java` | Audio focus while routing is on |
| `src/router/Main.java` | Command-line router, run on the phone with `app_process` |
| `app/` | The Android app |
| `app/src/local/appsound/RouterService.java` | Runs as shell under Shizuku and holds the policies |
| `app/libs/shizuku/` | Shizuku client libraries 13.1.5 |
| `stubs/` | Compile-only stand-ins for `@SystemApi` classes; never packaged |

## Building

The build scripts are PowerShell, for Windows. They need JDK 17 and the Android SDK
(`platforms;android-34`, `build-tools;34.0.0`) in `%LOCALAPPDATA%\Android\Sdk` or `ANDROID_HOME`.
There's no Gradle.

```powershell
.\build-app.ps1            # build the app into out\app
.\build-app.ps1 -Install   # and install it over USB
```

This signs with a debug key created on the first build. Android won't install it over a copy from
the Releases page, which has a different signature; uninstall that one first.

The command-line router works without Shizuku, with the phone connected over USB:

```powershell
.\build.ps1                # build it and push it to the phone
.\route.ps1 start speaker com.google.android.youtube
.\route.ps1 volume speaker 100
.\route.ps1 stop
```

## License

[MIT](LICENSE). Includes the Shizuku API libraries, also MIT; see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

This is an independent project, not affiliated with or endorsed by Samsung, Xiaomi or Shizuku.
