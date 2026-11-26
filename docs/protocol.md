# Capture-Helper-Protokoll

Der Capture-Helper (`capture-helper/`, läuft als Shell-Prozess) schickt Rohframes an genau einen Client.
Implementierungen: `FrameSender.java` (Helper) und `core/.../FrameReader.kt` (Client). **Beide synchron halten.**

## Transport

- Standard: abstrakter Unix-Socket `localabstract:ambisync` (Option `socket=`).
- Alternativ: TCP auf `127.0.0.1:<port>` (Option `tcp=<port>`).
- Vom PC: `adb forward tcp:27183 localabstract:ambisync`.
- In der App (Phase 2): voraussichtlich über die ADB-Verbindung selbst (`dadb.open("localabstract:ambisync")`),
  damit SELinux die direkte Verbindung App → Shell-Socket nicht blockiert.

## Ablauf

1. Helper startet, liest Displaygröße, wartet auf **einen** Client (Timeout `accept_timeout`, Standard 30 s).
2. Helper sendet den Handshake, danach Frames.
3. Frames kommen **nur, wenn sich das Bild ändert**. Bei einem Standbild bleibt der Datenstrom still,
   der Client behält den letzten Frame.
4. Schließt der Client die Verbindung, beendet sich der Helper.
5. Der Client sendet aktuell keine Daten. Die Richtung Client → Helper ist für spätere Steuerbefehle reserviert.

## Format (Big Endian)

Handshake (12 Byte):

| Feld | Typ | Wert |
|---|---|---|
| magic | int32 | `0x414D4249` („AMBI“) |
| version | int32 | 1 |
| pixelFormat | int32 | 1 = RGBA_8888 |

Frame (20 Byte Header + Nutzdaten):

| Feld | Typ | Bedeutung |
|---|---|---|
| width | int32 | Breite in Pixeln |
| height | int32 | Höhe in Pixeln |
| timestampNanos | int64 | Zeitstempel der Aufnahme (`CLOCK_MONOTONIC` des Geräts) |
| payloadLength | int32 | `width * height * 4` |
| payload | bytes | RGBA, zeilenweise, ohne Padding |

## Helper-Optionen

`width=160 height=0 fps=30 display=0 socket=ambisync tcp=0 accept_timeout=30`
(`height=0` = aus dem Seitenverhältnis des Displays berechnet).
