# Phase 0 – Machbarkeit und Geräteinfos

Gerät: Sony XR-65A80K, gemessen am 26.11.2026 per `adb` (192.168.10.10:5555).

## Checkliste

- [x] `adb connect <TV-IP>:5555` funktioniert, Schlüssel bestätigt
- [x] `scrcpy` zeigt Plex, YouTube und HDMI korrekt (manueller Test)
- [x] Android-Version ermittelt
- [x] Vordergrund-Activities ermittelt
- [x] Media-Session **während Plex-Wiedergabe** (`com.plexapp.android`, `state=3`)
- [x] HDR-Film in Plex wird aufgenommen (Bild sichtbar, Farben plausibel, leicht blass)
- [ ] DV-Profil-5-Datei testen – **verschoben**, gerade keine Testdatei vorhanden (HDR/PQ-Film funktioniert)
- [x] ADB über Netzwerk bleibt nach TV-Neustart aktiv (von Pascal getestet; `persist.adb.tcp.port=5555`)
- [x] Eigener Capture-Helper liefert Frames (siehe Phase 1)

## Geräteinfos

| Eigenschaft | Wert |
|---|---|
| Android | 12 (SDK 31) |
| Build | `Sony/BRAVIA_VH21_EU/BRAVIA_VH21:12/STT2.230505.001.S136` |
| SoC / ABI | MediaTek `mt5895`, **nur 32 Bit** (`armeabi-v7a`) |
| RAM | ca. 3 GB, davon ca. 0,7 GB verfügbar |
| Display | physisch 3840×2160, **logisch 1920×1080** (`wm size` Override), 60 Hz |
| HDR-Typen | 1, 2, 3 (Dolby Vision, HDR10, HLG) |
| ADB TCP | `persist.adb.tcp.port=5555`, `service.adb.tcp.port=5555` |

## Vordergrund-Activities

| Quelle | `mResumedActivity` |
|---|---|
| Plex | `com.plexapp.android/tv.plex.app.MainActivity` |
| YouTube | `com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.MainActivity` |
| HDMI-Eingang | `com.sony.dtv.tvx/.MainActivity` |
| Startbildschirm | `com.spocky.projengmenu/.ui.home.MainActivity` (Projectivy Launcher; System-Launcher wäre `com.google.android.apps.tv.launcherx`) |

**Wichtig:** `com.sony.dtv.tvx` zeigt sowohl HDMI als auch das TV-Programm (Tuner). Der Eingang lässt sich
über die aktive TV-Input-Session unterscheiden – das ist Standard-Android-TV (TIF) und damit herstellerunabhängig:

```
adb shell dumpsys tv_input | grep -A2 sessionStateMap
  inputId: com.sony.dtv.tvinput.external/.ExternalTvInputService/HW4
```

HDMI-Eingänge am A80K: `com.sony.dtv.tvinput.external/.ExternalTvInputService/HW2…HW6`.
Am Testtag war nur **HW4** belegt (`state: 0` = verbunden, `2` = getrennt).
Umschalten per ADB: `am start -a android.intent.action.VIEW -d content://android.media.tv/passthrough/<inputId URL-kodiert>`.

## Media-Sessions

`dumpsys media_session` liefert Paketname und `PlaybackState` (z. B. `state=2` = pausiert, `3` = spielt).
Beispiele am Testtag: `com.spotify.tv.android`, `state=2` (pausiert); `com.plexapp.android`, `state=3` (spielt), `actions=1002`.

## Phase-1-Ergebnis (Capture-Helper)

Methode: `SurfaceControl.createDisplay` (Android 12), Zielauflösung 160×90 RGBA.

| Quelle | Bildrate | Bild plausibel |
|---|---|---|
| Startbildschirm (animiert) | ca. 23 fps (so viel liefert die Animation) | ja |
| HDMI 4 | 29,9 fps (Ziel 30) | ja |
| YouTube-Menü (Standbild) | 1 Frame, dann nichts (erwartet: nur bei Bildänderung) | ja |
| Plex, HDR-Film (Cinemascope) | 2 Läufe, 148 und 240 Frames | ja; Letterbox oben/unten sichtbar; ein schwarzer Frame mit Lade-Kreis beim Puffern |

Latenz von der Aufnahme bis zum Senden im Helper: ca. 1–2 ms. Datenrate ca. 1,7 MB/s bei 30 fps über ADB/WLAN.

## HDR-Erkennung (für Phase 3/7)

Während der Plex-Wiedergabe zeigt `dumpsys SurfaceFlinger` die Video-Ebene mit
`dataspace=BT2020_ITU_PQ`, `hdr metadata types=7`, Quelle 3840×1600, Ausgabe `displayFrame=[0 280 3840 1880]`.
Daraus lassen sich ableiten:
- **HDR aktiv** (PQ → HDR10/DV, HLG wäre `BT2020_HLG`) → automatisches Farbprofil,
- **Letterbox-Position** direkt aus `displayFrame` als Ergänzung zur Bilderkennung.

Die Aufnahme selbst liefert ein SDR-Bild: Die Farben sind plausibel, aber etwas blass. Ausgleich per Farbprofil (Phase 3).
Unterstützte Decoder: u. a. `OMX.dolby.vision.dvhe.stn/dtr` (DV), HWC meldet `hdr10=true hlg=true dv=true`.
