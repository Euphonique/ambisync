# Frame protocol

AmbiSync receives the TV picture as a stream of small RGBA frames. The same protocol is spoken by

- the built-in **capture helper** (`capture-helper/`, a shell process started via ADB), and
- **capture plugins** (separate apps, see [plugins.md](plugins.md)).

Reference implementations: `capture-helper/.../FrameSender.java` (sender),
`core/.../capture/FrameReader.kt` and `FrameProtocol.kt` (receiver). Keep them in sync with this page.

## Connection

- One stream socket, one client at a time.
- The helper listens on an abstract unix socket (`localabstract:<name>`); the app reaches it through
  the ADB connection. From a PC, for tests: `adb forward tcp:27183 localabstract:<name>`.
- A plugin receives one end of a socket pair created by AmbiSync, through a binder call
  (see [plugins.md](plugins.md)). Apps may not connect to each other's unix sockets.

## Sequence

1. The connection is established (AmbiSync connects to the helper, or hands the plugin its end).
2. The source sends the **handshake** once, then **frames**.
3. Frames are sent **only when the picture changed**. A still picture produces no traffic; the client
   keeps the last frame. (A source may also send unchanged frames; that only costs bandwidth.)
4. The client may send **control messages** at any time (see below).
5. When the client closes the connection, the source stops sending. The helper exits; a plugin goes
   back to waiting for the next connection.

## Format

All integers are **big-endian** (`DataOutputStream` in Java).

### Handshake (source → client, 12 bytes)

| Field | Type | Value |
|---|---|---|
| magic | int32 | `0x414D4249` ("AMBI") |
| version | int32 | `1` |
| pixelFormat | int32 | `1` = RGBA_8888 |

The client closes the connection if any value differs.

### Frame (source → client, 20-byte header + payload)

| Field | Type | Meaning |
|---|---|---|
| width | int32 | Width in pixels, 1..1920 |
| height | int32 | Height in pixels, 1..1920 |
| timestampNanos | int64 | Capture time, `CLOCK_MONOTONIC` in ns (`System.nanoTime()`) |
| payloadLength | int32 | Must be exactly `width * height * 4` |
| payload | bytes | RGBA, row by row from the top left, no padding; alpha is ignored |

Recommended size: **160×90** (16:9) or similar. AmbiSync only needs the colours along the edges;
larger frames cost CPU without visible benefit. The size may change between frames.

Colours are interpreted as **sRGB**, as the panel shows them. HDR content should be tone-mapped to
SDR first (AmbiSync's built-in capture receives an SDR-mapped picture from the compositor).

### Control messages (client → source)

Single bytes, no framing:

| Byte | Meaning |
|---|---|
| `1`..`60` | Desired frames per second. AmbiSync asks for fewer frames while a video plays (5) than in menus (15), because on many TVs every capture costs the video a frame. Treat it as an upper limit; delivering fewer frames is fine. |
| other | Reserved: ignore. |

AmbiSync sends the current rate right after connecting and whenever it changes.

## Helper options (built-in capture only)

`width=160 height=0 fps=30 display=0 shot=1 pulse=1 socket=ambisync tcp=0 accept_timeout=30`

- `height=0`: derived from the display aspect ratio.
- `shot=1`: single screenshots (default); `shot=0` mirrors the display instead.
- `pulse=1`: with a mirror display, pause it between frames (default).
- `fps`: start rate; the client changes it at runtime with control bytes.
