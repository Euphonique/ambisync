# Capture plugins

A capture plugin is a separate Android app that delivers the TV picture to AmbiSync instead of the
built-in capture. Use it when a device offers a better way to get the picture than AmbiSync's
screenshots, for example dedicated capture hardware or per-zone colour statistics of the TV's picture
processor.

AmbiSync works without any plugin. Plugins are optional, installed separately, and can be removed at
any time; AmbiSync then falls back to its built-in capture.

A complete, working example lives in [`plugin-sample/`](../plugin-sample): it delivers a moving test
pattern. Start from it.

---

## Contents

- [How it works](#how-it-works)
- [Step 1: declare the service](#step-1-declare-the-service)
- [Step 2: serve frames](#step-2-serve-frames)
- [Step 3: install and select](#step-3-install-and-select)
- [Lifecycle in detail](#lifecycle-in-detail)
- [Security](#security)
- [Plugins that need elevated rights](#plugins-that-need-elevated-rights)
- [Performance and timing](#performance-and-timing)
- [Delivering zone colours instead of a picture](#delivering-zone-colours-instead-of-a-picture)
- [Testing and debugging](#testing-and-debugging)
- [Rules for plugins](#rules-for-plugins)
- [Versioning](#versioning)
- [Reference](#reference)

---

## How it works

```mermaid
sequenceDiagram
    participant A as AmbiSync
    participant S as Plugin service
    A->>A: find services with action app.ambisync.plugin.FRAME_SOURCE
    A->>S: bindService (only AmbiSync holds the permission)
    S-->>A: onBind: Binder
    A->>A: create socket pair
    A->>S: transact OPEN_STREAM (one end as file descriptor)
    S-->>A: handshake ("AMBI", v1, RGBA)
    A->>S: control byte: desired fps (e.g. 5)
    loop while capturing
        S-->>A: frame (160×90 RGBA) when the picture changes
    end
    A->>S: close the connection, unbindService
    S->>S: onDestroy: stop
```

1. AmbiSync looks for services with the intent action `app.ambisync.plugin.FRAME_SOURCE`.
2. While it captures, AmbiSync **binds** the plugin's service.
3. AmbiSync creates a **socket pair** and hands one end to the plugin with a single binder call
   (`OPEN_STREAM`). (Android does not let apps connect to each other's unix sockets, but passing a
   file descriptor over binder is allowed.)
4. Over that connection the plugin speaks the **[frame protocol](protocol.md)**: a handshake, then
   RGBA frames. AmbiSync sends single control bytes with the desired frame rate.
5. AmbiSync does everything else: edge colours per lamp, letterbox detection, colour profiles,
   smoothing, streaming to the Hue Bridge.

---

## Step 1: declare the service

In the plugin's `AndroidManifest.xml`:

```xml
<service
    android:name=".MyFrameSource"
    android:exported="true"
    android:permission="app.ambisync.permission.BIND_FRAME_SOURCE">
    <intent-filter>
        <action android:name="app.ambisync.plugin.FRAME_SOURCE" />
    </intent-filter>
    <meta-data android:name="app.ambisync.plugin.api" android:value="1" />
    <meta-data android:name="app.ambisync.plugin.label" android:resource="@string/plugin_label" />
    <meta-data android:name="app.ambisync.plugin.priority" android:value="10" />
</service>
```

| Element | Required | Meaning |
|---|---|---|
| `android:exported="true"` | yes | AmbiSync is another app. |
| `android:permission` | yes, exactly this value | Only apps holding `app.ambisync.permission.BIND_FRAME_SOURCE` (AmbiSync) can bind. AmbiSync ignores plugins without it. |
| action `app.ambisync.plugin.FRAME_SOURCE` | yes | How AmbiSync finds the plugin. |
| `app.ambisync.plugin.api` | yes | Plugin API version. Currently `1`. |
| `app.ambisync.plugin.label` | recommended | Name shown in AmbiSync, as string resource or plain text. Falls back to the service label. |
| `app.ambisync.plugin.priority` | optional | Higher wins in *Automatic* mode when several plugins are installed. Default `0`. |

A plugin needs no launcher activity and no permissions of its own for this contract. Anything your
source itself needs (e.g. access to vendor interfaces) is up to you.

If AmbiSync finds the service but ignores it, the reason is shown under
**Devices → Capture** ("Ignored: …").

---

## Step 2: serve frames

Return a `Binder` from `onBind` that answers one call. AmbiSync sends it with

- interface descriptor `app.ambisync.plugin.IFrameSource`,
- code `IBinder.FIRST_CALL_TRANSACTION` (= 1), named `OPEN_STREAM` here,
- one file descriptor: the plugin's end of a stream socket.

```kotlin
class MyFrameSource : Service() {
    @Volatile private var running = false

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onBind(intent: Intent?): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface("app.ambisync.plugin.IFrameSource")
            val connection: ParcelFileDescriptor = data.readFileDescriptor()
            thread {                       // binder threads must return quickly
                try { stream(connection) } catch (_: IOException) { } finally { connection.close() }
            }
            reply?.writeNoException()
            return true
        }
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}
```

On the connection: handshake, then frames. All integers big-endian:

```kotlin
private fun stream(connection: ParcelFileDescriptor) {
    val input = FileInputStream(connection.fileDescriptor)     // control bytes from AmbiSync
    val out = DataOutputStream(FileOutputStream(connection.fileDescriptor).buffered())
    out.writeInt(0x414D4249) // "AMBI"
    out.writeInt(1)          // protocol version
    out.writeInt(1)          // pixel format: RGBA_8888
    out.flush()

    while (running) {
        val rgba: ByteArray = grabPicture()   // your source, e.g. 160×90×4 bytes
        out.writeInt(160)
        out.writeInt(90)
        out.writeLong(System.nanoTime())      // CLOCK_MONOTONIC
        out.writeInt(rgba.size)               // must be width * height * 4
        out.write(rgba)
        out.flush()
        // wait for the next picture (see "Performance and timing")
    }
}
```

Read the control bytes on a second thread (`input.read()`): a value of 1..60 is the desired frame
rate; `-1` means AmbiSync closed the connection, so stop. See
[`TestPatternSource.kt`](../plugin-sample/src/main/java/app/ambisync/plugin/sample/TestPatternSource.kt)
for the complete version.

AmbiSync may call `OPEN_STREAM` again later (e.g. after a reconnect). Each call brings a new
connection; the old one is closed by then.

The full byte layout is in [protocol.md](protocol.md).

---

## Step 3: install and select

1. Install the plugin APK on the TV: `adb install my-plugin.apk`.
2. In AmbiSync open **Devices → Capture**. The plugin is listed with its label.
3. Choose it. The default is **Built-in**: AmbiSync never uses a plugin unless it is chosen. With
   **Automatic**, AmbiSync uses the installed plugin with the highest priority, and the built-in
   capture if there is none.

The choice applies right away; the capture restarts. The status page shows the source
("Capturing · 160×90 · 5 fps · *your label*").

Switching is also possible from the **quick menu** (remote key): the row **Capture** cycles through
Built-in, Automatic and the installed plugins. It only appears when at least one plugin is installed,
and applies after a short pause, so scrolling through the options does not restart the capture each
time.

---

## Lifecycle in detail

| Moment | AmbiSync | Plugin should |
|---|---|---|
| Capture starts (sync begins) | `bindService(…, BIND_AUTO_CREATE)`, waits up to 5 s for the binding | Return a `Binder` from `onBind` (not `null`). |
| Right after binding | Creates a socket pair, calls `OPEN_STREAM` with one end | Start a thread for the connection, return at once; send the handshake. |
| Connected | Sends the current frame rate, then whenever it changes | Respect it as an upper limit. |
| Running | Reads frames | Send a frame whenever the picture changes. |
| Capture stops (pause behaviour, TV off, other source, AmbiSync stops) | Closes its end of the connection, `unbindService` | Stop sending; Android calls `onDestroy` when no one is bound. |
| Connection lost / plugin crashed | Retries with backoff (1 s, 2 s, 4 s … up to 30 s) | Be ready to accept a new connection. |

**Fallback:** if the plugin cannot be bound or does not accept `OPEN_STREAM`, AmbiSync uses its
built-in capture for that session. After three failed starts in a row it stops trying the plugin
until the capture restarts (e.g. after changing the choice in Devices → Capture).

AmbiSync never starts the plugin otherwise: no broadcasts, no activities, no background work while
nothing is synced.

---

## Security

- **Only AmbiSync can bind the plugin.** The service is protected by
  `app.ambisync.permission.BIND_FRAME_SOURCE`, which AmbiSync declares and holds.
- **Nobody can listen in or inject frames.** The connection is a socket pair created by AmbiSync;
  one end is handed only to the plugin component AmbiSync bound explicitly. There is no socket name
  other apps could connect to.
- **Plugins may check the caller** for extra safety: in `onTransact`, `Binder.getCallingUid()` maps
  to AmbiSync's package (`packageManager.getNameForUid(uid) == "app.ambisync"`).
- **The plugin receives nothing from AmbiSync** except the frame-rate byte. Bridge keys, lamp
  positions and settings never leave AmbiSync.
- Install plugins only from sources you trust: a plugin sees the TV picture it delivers.

---

## Plugins that need elevated rights

Some sources are only reachable with more rights than a normal app has. AmbiSync does **not**
provide such rights to plugins; each plugin obtains what it needs itself, with the user's consent:

| Rights | How the plugin gets them |
|---|---|
| **Root** | On a rooted device, a root manager (e.g. Magisk, KernelSU) controls root access. The plugin runs commands through `su` (`ProcessBuilder("su", "-c", "…")`). On first use the root manager asks the user whether to grant this plugin root; the answer is remembered. AmbiSync itself stays unrooted. |
| **Shell (ADB)** | The plugin opens its own ADB connection to the device, as AmbiSync does (see `app/.../adb/AdbSelfClient.kt`). The TV then asks the user to allow that plugin's key. |

Notes for plugin authors:

- **AmbiSync never passes on its own ADB connection or key.** Otherwise any installed plugin would
  get shell rights without the user noticing.
- **Check and explain.** Detect whether root is available (`su` exists and works) and say clearly in
  the plugin (e.g. in its label or a log line) when it is missing, instead of delivering black frames.
  While a plugin cannot start, AmbiSync falls back to its built-in capture.
- **Root can be lost.** On some devices root does not survive a reboot. The plugin should then fail
  to start cleanly (AmbiSync falls back) and work again once root is back.
- **Ask for root only when AmbiSync binds the plugin**, not at installation or in the background.
- Root and shell rights do not change the [rules for plugins](#rules-for-plugins): no circumvention
  of content protection.

---

## Performance and timing

- **Frame size:** 160×90 is plenty. AmbiSync uses only the edges.
- **Frame rate:** follow the control byte. 5 per second while videos play is enough thanks to
  AmbiSync's prediction and smoothing; 15 in menus and games. More than 30 brings nothing.
- **Only send changes:** if your source can tell that nothing changed, send nothing. AmbiSync keeps
  the last frame and keeps the lamps steady.
- **Latency:** send a frame as soon as you have it. Timestamps help AmbiSync, but are not used for
  delaying.
- **Do not disturb the video.** The point of a plugin is usually to be *cheaper* than screenshots.
  If your source costs the video frames, check with the method in [Testing](#testing-and-debugging).

---

## Delivering zone colours instead of a picture

Some sources only provide a few colours per screen region (e.g. statistics of the TV's picture
processor), not a picture. Paint them into a small frame and send that:

- Use a frame with the screen's aspect ratio, e.g. 16×9 or 32×18 pixels.
- Fill each region of the frame with the colour your source reports for that region of the screen
  (top edge into the top rows, left edge into the left columns, and so on).
- Keep the edges accurate; the centre matters little.

AmbiSync then treats it like any picture: each lamp picks up the edge region it stands next to.

---

## Testing and debugging

**Logs**

```sh
adb logcat -s AmbiSync            # AmbiSync: "Starting plugin …", fallbacks, errors
adb logcat -s AmbiSyncSamplePlugin # the sample plugin's own tag
```

**Is the plugin found?** Devices → Capture lists it, or shows why it was ignored.

**Does the plugin deliver frames?** Choose it under Devices → Capture and start the sync. The status
page then shows "Capturing · 160×90 · … fps · *your label*", and the log says
`Starting plugin "…"` followed by `Receiving 160×90`. If the plugin fails, the log says why and that
AmbiSync fell back to the built-in capture.

**Does it disturb videos?** While a video plays, compare the frame timing of the video layer with
and without your plugin:

```sh
adb shell dumpsys SurfaceFlinger --list | grep SurfaceView   # find the video layer
adb shell dumpsys SurfaceFlinger --latency '<layer name>'    # 2nd column: present times in ns
```

Even intervals (e.g. all 33 ms for a 30 fps video) mean no dropped frames.

**Checklist before you publish a plugin**

- [ ] Service exported, protected by `app.ambisync.permission.BIND_FRAME_SOURCE`
- [ ] Meta-data `api` and `label` set
- [ ] `onBind` returns a `Binder` that answers `OPEN_STREAM` and returns quickly
- [ ] Handshake values exactly as specified, integers big-endian
- [ ] `payloadLength == width * height * 4`
- [ ] Follows the frame-rate control byte
- [ ] Handles a new `OPEN_STREAM` after AmbiSync disconnected
- [ ] Stops all work in `onDestroy`
- [ ] Videos still play smoothly while it runs

---

## Rules for plugins

- **No circumvention of content protection.** A plugin must not read or reconstruct pictures that
  the system protects (DRM-protected video, HDCP-protected inputs, secure layers). Sources that the
  device provides for this purpose are fine, for example colour statistics computed by the TV's own
  picture processor without access to the protected picture.
- Do not collect, store or send the picture anywhere else.
- Clearly name the devices a plugin is meant for. Device-specific plugins should refuse to run on
  other devices rather than deliver wrong colours.

---

## Versioning

- `app.ambisync.plugin.api` is the version of this contract (manifest + protocol). It is `1`.
- AmbiSync ignores plugins with an API version it does not know and says so under Devices → Capture.
- Compatible additions (new optional meta-data, new control bytes) keep version 1. Plugins must
  ignore control bytes they do not know.
- A change that breaks existing plugins gets a new version; AmbiSync will then support both for a
  transition period.

---

## Reference

| Name | Value |
|---|---|
| Intent action | `app.ambisync.plugin.FRAME_SOURCE` |
| Permission | `app.ambisync.permission.BIND_FRAME_SOURCE` |
| Meta-data | `app.ambisync.plugin.api` (int), `app.ambisync.plugin.label` (string/resource), `app.ambisync.plugin.priority` (int) |
| Binder call | descriptor `app.ambisync.plugin.IFrameSource`, code `IBinder.FIRST_CALL_TRANSACTION` (1), argument: one file descriptor (stream socket) |
| API version | `1` |
| Protocol | [protocol.md](protocol.md): handshake `AMBI`/1/1, frames RGBA, control byte = fps |
| AmbiSync code | `app/.../plugin/FrameSourcePlugins.kt` (discovery), `app/.../capture/FrameStream.kt` (connection) |
| Example | [`plugin-sample/`](../plugin-sample) |

Build the example:

```sh
./gradlew :plugin-sample:assembleRelease
adb install plugin-sample/build/outputs/apk/release/plugin-sample-release.apk
```
