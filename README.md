# AmbiSync

<img width="640" height="360" alt="Ambisync Logo" src="https://github.com/user-attachments/assets/c4d93023-9ef5-483a-ad39-71735940e5fa" />

Ambilight for Android TV with Philips Hue: AmbiSync captures the TV picture and streams its colours
to a Hue entertainment area in real time. It is a standalone Android TV app with no PC and no root.
If a Hue Play HDMI Sync Box is present, AmbiSync hands HDMI sources over to it.

> Not an official Philips Hue / Signify product. "Philips Hue" and "Hue" are trademarks of Signify.

## Features

- **Live sync**:
  - for TV apps (Plex, YouTube, Netflix, …), the home screen, HDMI inputs and live TV;
  - about 30 fps capture and 50 Hz streaming over the Hue Entertainment API (DTLS);
  - letterbox detection and scene-cut detection.
- **Sources**: per source Off / Automatic / colour profile. HDMI is set per port, optionally
  "Sync Box". Game consoles are detected via HDMI-CEC names.
- **Colour profiles**: Standard, HDR, Calm, Game, with automatic HDR detection. Further colour
  settings: brightness, saturation, smoothing, vivid mode, logo filter, per-lamp white balance
  (calibration), and a night mode with a time window.
- **Behaviour** (what the lamps do when nothing syncs): for pause, menus, apps without sync and
  TV off, either keep the lamps as they are, turn them off, restore their previous state, or
  recall a Hue scene.
- **Entertainment areas**:
  - choose the area in the app, with sketches of the lamp positions (top and front view);
  - roles per lamp: *Ambilight* (follows its edge of the picture), *Room light* (calm, dimmed mood
    of the whole picture, e.g. ceiling lamps) or *Off*;
  - a preview lights up the focused lamp, including single segments of gradient strips.
- **Hue Play HDMI Sync Box**: optional. AmbiSync switches between the box (HDMI) and its own capture
  (apps) automatically.
- **Coexistence**: if another app (Hue Sync on a PC, a music app, another TV) streams to the area,
  AmbiSync does not take over by itself. It shows a notice and resumes when the area is free again.
- **Remote control**: two configurable keys (sync on/off, quick menu). The quick menu is an
  overlay with mode, area, profile and brightness.
- **Setup wizard**:
  - finds the bridge and Sync Box via mDNS, the Hue discovery service, a scan of the local network,
    or a manually entered IP address;
  - when a device's IP changes later, it is followed automatically.
- **Languages**: German and English, following the system language.

## How it works

Android does not let normal apps capture the screen of other apps on a TV without a confirmation
each time. AmbiSync therefore connects to the **TV's own ADB daemon** (`127.0.0.1:5555`), which gives
it shell rights without root. Through that connection it:

1. starts a small capture helper (`capture-helper`, run via `app_process`). The helper mirrors the
   display into a 160×90 image and streams the frames over a local socket;
2. reads the foreground app, the active TV input (`dumpsys tv_input`), the playback state and the HDR
   state of the picture;
3. grants itself the permissions it needs (usage access, notification listener, accessibility
   service for the remote keys).

The app turns the frames into one colour per lamp (`core`): edge regions per lamp position, linear-light
averaging and smoothing. It streams the colours to the bridge with HueStream v2 over DTLS 1.2 (PSK).

**ADB access** has to be allowed once by the user. Two ways are supported:

| Device offers | What happens |
|---|---|
| *USB debugging* / *Network debugging* (port 5555), e.g. Sony Android 12 | AmbiSync connects, the TV asks "Allow debugging?" once, choose *Always allow*. |
| Only *Wireless debugging* (Android 11+, random port, pairing code), e.g. Chromecast with Google TV after Android 14, Google TV Streamer, newer TCL | The accessibility service *AmbiSync pairing* reads the six-digit code from the *Pair device with pairing code* window and pairs automatically. AmbiSync then opens port 5555 through the paired TLS connection whenever needed. |

The wizard detects which way applies and guides through it with a checklist.

## Requirements

- Android TV / Google TV device, Android 8.0 (API 26) or newer. Tested on a Sony XR-65A80K
  (Android 12) and in the Android TV 14 emulator.
- Developer options unlocked, with USB/network debugging or wireless debugging enabled.
- Philips Hue Bridge (v2 / Pro) with an **entertainment area**, created in the Hue app under
  *Settings → Entertainment areas*.
- Optional: Hue Play HDMI Sync Box.

## Installation

AmbiSync is not in the Play Store. Install the APK from `dist/` (or a release) by sideloading:

```bash
adb install -r AmbiSync-<version>.apk
```

Then open AmbiSync. The setup wizard guides through debugging, bridge pairing, the entertainment
area, the optional Sync Box, the sources and the remote keys.

## Known limitations

- **DRM-protected video** (e.g. Apple TV+, some Netflix content) only delivers a black picture to
  any capture. AmbiSync shows a notice and keeps the lamps as configured.
- **Wireless debugging only works over Wi-Fi.** A device on Ethernet that offers no classic network
  debugging cannot be used.
- Some devices hide the developer options completely (e.g. some TCL models for the Chinese market).
- One bridge at a time. Switching to another bridge means pairing again.
- Not yet tested on real devices: wireless debugging, HDMI detection on other manufacturers,
  Dolby Vision profile 5.

## Capture plugins

AmbiSync can take the picture from a **capture plugin** instead of its built-in capture: a separate
app, e.g. for a TV model with its own capture hardware. Plugins are optional and switchable under
**Devices → Capture** or in the quick menu; without one, AmbiSync works as before.

- Guide for plugin authors: [docs/plugins.md](docs/plugins.md)
- Frame protocol: [docs/protocol.md](docs/protocol.md)
- Example plugin (moving test pattern): [plugin-sample/](plugin-sample)

## Project structure

| Module | Contents |
|---|---|
| `app/` | Android TV app (Kotlin, Compose for TV): sync service and controller, UI and wizard, Hue / Sync Box clients, ADB self-connection, source and playback detection |
| `capture-helper/` | Screen capture as a shell process (Java, started via `app_process`); bundled into the app as `assets/ambisync-helper.jar` |
| `core/` | Platform-independent, unit-tested logic: frame protocol, colour engine, smoothing, HueStream packets, orchestrator / policy |
| `scripts/`, `tools/` | PC tools for tests over ADB, release build |
| `plugin-sample/` | Example capture plugin: a moving test pattern, template for own plugins |
| `docs/` | Plugin guide, frame protocol, phase 0 findings |

[HANDOFF.md](HANDOFF.md) contains the original project brief (German) and a status table per version.

## Development

Requirements: JDK 17, Android SDK (platform 35, build-tools 35; path in `local.properties`), `adb`,
and Python 3 with Pillow for the capture spike.

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew :core:test :capture-helper:assembleRelease :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Capture spike

Builds the helper, starts it on the TV and saves frames as PNG under `frames/`:

```bash
scripts/helper-spike.sh plex                # label for the file names
scripts/helper-spike.sh hdmi width=64 fps=25
SECONDS_TO_RECORD=30 scripts/helper-spike.sh plex
```

Choose the device with `ANDROID_SERIAL=<ip>:5555`.

### Release build

```bash
scripts/build-release.sh   # -> dist/AmbiSync-<version>.apk, signed with the release key
```

The keystore lives outside the repository. Its path and passwords come from
`~/.gradle/gradle.properties` (`AMBISYNC_KEYSTORE`, `AMBISYNC_KEYSTORE_PASSWORD`, `AMBISYNC_KEY_ALIAS`,
`AMBISYNC_KEY_PASSWORD`). Updates only install over an existing installation when they are signed
with the same key. The version is set via `versionCode` / `versionName` in `app/build.gradle.kts`.

The release APK leaves out the x86 native libraries of the TLS/pairing stack. TVs use ARM; on x86
emulators the app runs, but wireless-debugging pairing is unavailable.

### Emulator

An Android TV emulator is useful for other Android versions, the English UI and the ADB flows:

```bash
sdkmanager "emulator" "system-images;android-34;android-tv;x86"
avdmanager create avd -n AmbiSync_TV34 -k "system-images;android-34;android-tv;x86" -d tv_1080p
```

- Set `hw.keyboard = yes` in the AVD's `config.ini`. Otherwise the emulator's virtual remote and
  console key events do not reach the device.
- The TV emulator has no working Wi-Fi, so wireless debugging cannot be tested there. Use a phone
  image (`google_apis;x86_64`), which uses the same ADB protocol.
- The emulator always listens on port 5555.
- mDNS does not pass the emulator's NAT. Bridge and Sync Box are found via the discovery service or
  by entering their IP address.

## Third-party libraries

[dadb](https://github.com/mobile-dev-inc/dadb) (ADB client),
[libadb-android](https://github.com/MuntashirAkon/libadb-android) (ADB pairing / TLS, used under Apache-2.0),
[Conscrypt](https://github.com/google/conscrypt), [Bouncy Castle](https://www.bouncycastle.org/)
(DTLS, certificates), AndroidX / Compose for TV.
