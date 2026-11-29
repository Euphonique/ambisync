# AmbiSync

<img width="1254" height="1254" alt="Ambisync Neon-TV-Icon" src="https://github.com/user-attachments/assets/3b7247db-c3b9-4847-99a6-e8eb2199a15a" />


Hue-Lichtsync als eigenständige Android-TV-App.
## Module

| Modul | Inhalt |
|---|---|
| `app/` | Android-TV-App (Kotlin, Compose for TV): Einrichtungsassistent, Einstellungen, später Service |
| `capture-helper/` | Bildaufnahme als Shell-Prozess (Java, wird per `app_process` gestartet) |
| `core/` | Plattformunabhängige Logik (Frame-Protokoll, später Farben und Zustandsmaschine) |
| `tools/`, `scripts/` | PC-Werkzeuge für Tests über ADB |
| `docs/` | Phase-0-Ergebnisse, Protokoll |

## Voraussetzungen (Entwicklungsrechner)

- JDK 17 (hier: `~/.local/share/jdk/jdk-17.0.21.1+2`)
- Android SDK (hier: `~/Android/Sdk`, Pfad in `local.properties`)
- `adb`, Python 3 mit Pillow

```bash
export JAVA_HOME=~/.local/share/jdk/jdk-17.0.21.1+2
./gradlew :core:test :capture-helper:assembleRelease :app:assembleDebug
```

## Capture-Spike (Phase 1)

Baut den Helper, startet ihn auf dem TV und speichert Frames als PNG unter `frames/`:

```bash
scripts/helper-spike.sh plex                # Label für die Dateinamen
scripts/helper-spike.sh hdmi width=64 fps=25
SECONDS_TO_RECORD=30 scripts/helper-spike.sh plex
```

Standardgerät ist `192.168.10.10:5555`, ein anderes über `ANDROID_SERIAL=…`.

## Release bauen

```bash
scripts/build-release.sh   # -> dist/AmbiSync-<version>.apk, signiert mit dem Release-Schlüssel
```

Der Schlüssel liegt außerhalb des Repos (`~/.android/ambisync-release.jks`), Pfad und Passwörter in
`~/.gradle/gradle.properties` (`AMBISYNC_KEYSTORE`, `AMBISYNC_KEYSTORE_PASSWORD`, `AMBISYNC_KEY_ALIAS`,
`AMBISYNC_KEY_PASSWORD`). Ohne Schlüssel lassen sich Updates nicht über installierte Versionen spielen.
Versionsnummer: `versionCode`/`versionName` in `app/build.gradle.kts`.

## App installieren

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
