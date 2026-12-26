# Übergabe: „AmbiSync“ – Hue-Lichtsync als eigenständige Android-TV-App

> Projektbrief für Claude Code. Arbeitsname `AmbiSync`, gern umbenennen.
> Code und Kommentare auf Englisch, Doku auf Deutsch.

## 1. Kontext und Problem

- Fernseher: **Sony XR-65A80K** (OLED, Google TV, Dolby Vision, kein HDR10+).
- Beleuchtung: **Philips Hue** mit **Hue Bridge Pro** (192.168.10.12, per mDNS gefunden) und Entertainment-Bereich hinter dem TV.
- **Hue Play HDMI Sync Box (alte 4K-Version)** synct alles, was per HDMI durchläuft (z. B. Nintendo Switch 2).
- Medien liegen auf einem Synology-NAS mit **Plex Media Server**. Home Assistant läuft als VM auf dem NAS. Heimnetz: `192.168.10.0/24`.
- Entwicklungsrechner: Zorin OS (Linux) mit `adb` und `scrcpy`.

**Problem:** Dolby Vision Profil 5 (WEB-DLs) wird nur von der **Plex-App direkt auf dem TV** korrekt dargestellt. Die Sync Box sieht keine TV-internen Apps, also gibt es dabei keinen Lichtsync. Hue Sync TV gibt es nur für Samsung und LG, nicht für Sony bzw. Google TV.

**Ziel:** Eine **eigenständige Android-TV-App** (kein zusätzliches Gerät), die
1. erkennt, was am TV gerade läuft (HDMI-Eingang oder TV-App),
2. bei HDMI die Sync Box synchronisieren lässt, **falls eine vorhanden ist**, sonst das HDMI-Bild selbst abgreift,
3. bei TV-Apps (vor allem Plex) das Bild abgreift, Farbzonen berechnet und sie über die **Hue Entertainment API** an die Lampen streamt,
4. automatisch und konfliktfrei zwischen beiden Quellen umschaltet,
5. über eine **moderne TV-Oberfläche** eingestellt wird, mit einem **Einrichtungsassistenten** für die Ersteinrichtung.

**Zielgeräte:** Primär der A80K, aber die App soll **auf anderen Android-TV-/Google-TV-Geräten** laufen
(andere TV-Marken, Streaming-Boxen). Nichts Sony-Spezifisches fest einbauen; Geräteunterschiede über
Standard-APIs, Erkennung zur Laufzeit und Einstellungen abfangen (siehe 5.6).

### Ergänzte Anforderungen (26.11.2026)
- **HDMI ohne Sync Box:** Die Sync Box ist optional. Ohne Sync Box ist für HDMI die eigene Aufnahme der Normalfall,
  nicht nur ein Rückfall. Am A80K nachgewiesen (Phase 1: HDMI 4 mit 30 fps).
- **Andere Android-TV-Geräte:** minSdk 26 (Android 8), Aufnahme mit Fallbacks für verschiedene Android-Versionen,
  HDMI-Erkennung über das TV Input Framework statt über Sony-Paketnamen.
- **Moderne TV-Oberfläche + Einrichtungsassistent:** Compose for TV (Material 3), vollständig per Fernbedienung bedienbar.
  Der Assistent führt durch ADB-Freigabe, Bridge-Kopplung, Bereichswahl, optionale Sync Box und Quellen.

## 2. Ergebnis Machbarkeitstest (Phase 0)

- `adb connect <TV-IP>:5555` funktioniert, Schlüssel am TV bestätigt.
- `scrcpy` (Shell-Rechte über ADB) zeigt das Bild bei **Plex, YouTube und dem HDMI-Eingang** korrekt. Der A80K rechnet also Video-Ebene und HDMI-Eingang in die Aufnahme ein.
- **Daraus folgt:** Aufnahme mit Shell-Rechten (wie scrcpy) ist der gewählte Weg. MediaProjection (normale App-Rechte) wurde nicht getestet und ist nur Plan B.
- Kein Netflix vorhanden, DRM-Fall muss nicht getestet werden.

**Noch offen (vor Phase 1 nachholen, Ergebnisse in `docs/phase0.md`):**
- Android-Version: `adb shell getprop ro.build.version.release` und `ro.build.version.sdk`
- Aktive Media-Sessions während Plex-Wiedergabe: `adb shell dumpsys media_session` (zeigt Paketname und Zustand)
- Vordergrund-Activity für Plex, HDMI-Eingang, YouTube, Startbildschirm:
  `adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity"`
- Test einer DV-Profil-5-Datei in Plex (Bild sichtbar? Farbabweichung?)
- Bleibt ADB über Netzwerk nach einem TV-Neustart aktiv?

## 3. Bekannte Grenzen (nicht lösbar, nicht versuchen)

- **DRM-Inhalte** (Widevine L1, Secure Surfaces) bleiben auch mit Shell-Rechten schwarz. **Kein** Versuch, das zu umgehen.
- Die Aufnahme liefert ein SDR-Bild; HDR/DV-Inhalte kommen evtl. blass oder verschoben an. Ausgleich über konfigurierbare Farbkorrektur.
- Kein Root, keine Firmware-Eingriffe am TV.

## 4. Architektur

```
┌──────────────────────────── Sony A80K (Google TV) ─────────────────────────────┐
│                                                                                │
│  AmbiSync-App (Kotlin, Foreground Service)                                   │
│   ├─ AdbSelfClient ──TCP localhost:5555──► adbd (Shell-Rechte)                 │
│   │                                          │ startet per app_process         │
│   │                                          ▼                                 │
│   │                                   CaptureHelper (Shell-UID, eigenes .jar)  │
│   │                                          │ Rohframes 64×36…160×90 RGBA     │
│   ├─ FrameReceiver ◄──── LocalSocket ────────┘                                 │
│   ├─ SourceDetector (Vordergrund-App)                                          │
│   ├─ ColorEngine ──► HueStreamer ──DTLS-PSK/UDP 2100──► Hue Bridge             │
│   ├─ SyncBoxClient ──HTTPS-REST──► Hue Sync Box                                │
│   ├─ PlaybackWatcher (MediaSessions: Play/Pause/Stop)                          │
│   ├─ Orchestrator (Zustandsmaschine)                                           │
│   └─ UI (Compose for TV): Einrichtung, Status, Profile                         │
└────────────────────────────────────────────────────────────────────────────────┘
```

### 4.1 Komponenten

| Modul | Aufgabe |
|---|---|
| `adb` | Verbindet sich als ADB-Client mit dem eigenen TV (`127.0.0.1:5555`), eigener RSA-Schlüssel, einmalige Bestätigung am TV. Kandidat: Bibliothek **dadb** (Kotlin, Apache 2.0) – prüfen. Alternative: **Shizuku** als optionales Backend. |
| `capture-helper` | Separates Java/Kotlin-Modul, als `.jar`/dex gebaut, per ADB nach `/data/local/tmp/` kopiert und mit `CLASSPATH=… app_process / <MainClass>` als Shell-Prozess gestartet (Prinzip wie `scrcpy-server`). Spiegelt das Display in eine winzige `ImageReader`-Surface und schickt **Rohframes ohne H.264-Kodierung** über einen `LocalSocket` (abstrakter Namespace) an die App. |
| `source` | Ermittelt die Vordergrund-App. Bevorzugt `UsageStatsManager` (Berechtigung beim Setup per Shell gewähren: `appops set <pkg> GET_USAGE_STATS allow`), Fallback `dumpsys` über ADB. **HDMI-Erkennung herstellerunabhängig** über die aktive TV-Input-Session (`dumpsys tv_input`, `TvInputInfo.TYPE_HDMI`), nicht über Paketnamen (am A80K zeigt `com.sony.dtv.tvx` sowohl HDMI als auch Tuner). Zuordnung per Konfiguration: `hdmi`, `capture` (Plex, YouTube …), `off`. |
| `color` | Letterbox-/Pillarbox-Erkennung, Farbzonen passend zu den Hue-Kanälen, HDR-Korrektur, Glättung. Reines Kotlin, gut testbar. |
| `hue` | Bridge finden (mDNS/Discovery), Kopplung per Link-Taste, Entertainment-Konfigurationen auslesen und **in der UI zur Auswahl anbieten** (Name, Anzahl Lampen, Vorschau der Kanalpositionen; später wechselbar), Streaming starten/stoppen, DTLS-PSK (Kandidat: **BouncyCastle `bctls`**), HueStream-v2-Pakete. |
| `syncbox` | Lokale REST-API der Sync Box: Registrierung, Sync an/aus, Status. Selbstsigniertes Zertifikat (pinnen statt global vertrauen). |
| `orchestrator` | Zustandsmaschine: entscheidet, wer synct; **nie zwei Quellen gleichzeitig** auf dem Entertainment-Bereich. |
| `playback` | Erkennt Abspielzustand lokal über `MediaSessionManager.getActiveSessions()` mit einem `NotificationListenerService` als Berechtigungsnachweis (Freigabe beim Setup, notfalls per Shell: `cmd notification allow_listener <pkg>/<Service>`). Liefert pro App: spielt / pausiert / gestoppt. Ersetzt Plex-Webhooks; kein Plex Pass nötig. |
| `ui` | Compose for TV (Material 3, modernes dunkles Design, Fokus-Navigation per Fernbedienung): **Einrichtungsassistent** (Willkommen → ADB freigeben → Bridge koppeln → Bereich wählen → Sync Box (optional) → Quellen → Fertig), Statusanzeige, Einstellungen (Quellen, Farbe, Geräte), Profile, Ein/Aus. Grundgerüst steht seit Phase 1. |

**Bewusst nicht vorgesehen:** kein lokaler HTTP-Server, keine Plex-Webhooks, keine Home-Assistant-Schnittstelle. Alles läuft in der App; Netzwerkverbindungen gibt es nur zur Hue Bridge und zur Sync Box im Heimnetz (plus ADB an `localhost`).

### 4.2 Zustandsmaschine

- `hdmi` **mit Sync Box** → eigenes Streaming stoppen → Sync Box `syncActive: true`.
- `hdmi` **ohne Sync Box** (oder Sync Box per Einstellung deaktiviert) → wie `capture`.
- `capture` → Sync Box `syncActive: false` → kurz warten, bis der Entertainment-Bereich frei ist → Capture + Streaming starten.
- Innerhalb von `capture` steuert `playback` das Verhalten: **spielt** → Sync aktiv; **pausiert** → konfigurierbar (Sync einfrieren oder gedimmte Ruhe-Szene); **gestoppt / Menü** → konfigurierbar (Sync weiterlaufen lassen oder Ruhe-Szene). Für Apps ohne Media-Session gilt einfach: Vordergrund = Sync aktiv.
- `off` / TV-Standby → alles aus (oder konfigurierbare Ruhe-Szene).
- Entprellen: Wechsel erst nach ca. 2 s stabilem Zustand.
- Manuelles Override (dauerhaft an/aus) über UI und API.
- Rückfallebene: Ist eine eingerichtete Sync Box nicht erreichbar, läuft bei `hdmi` die eigene Aufnahme (konfigurierbar).

## 5. Technische Details (vor Umsetzung gegen aktuelle Doku prüfen)

### 5.1 Capture-Helper
- Vorlage: `scrcpy-server` (Apache 2.0; Lizenzhinweise und NOTICE übernehmen, wenn Code genutzt wird). Relevant sind dort die Display-Spiegelung mit Shell-Rechten und die Behandlung unterschiedlicher Android-Versionen.
- Zielauflösung klein (64×36 bis 160×90), 25–30 fps, Format RGBA_8888 oder RGB_565.
- Protokoll über LocalSocket schlicht halten: Header (Breite, Höhe, Zeitstempel) + Pixeldaten.
- Helper beendet sich selbst, wenn die App-Verbindung abbricht. App startet ihn bei Bedarf neu.
- **Spike zuerst vom PC aus testen:** Helper per `adb push` + `adb shell app_process …` starten und Frames per `adb forward` auf den PC holen, bevor die App ihn selbst startet.

### 5.2 ADB-Selbstverbindung
- Beim ersten Start eigenes RSA-Schlüsselpaar erzeugen und in App-Speicher ablegen; Nutzer bestätigt einmalig „Immer zulassen“.
- Nach TV-Neustart automatisch neu verbinden (Boot-Receiver → Foreground Service). Falls Netzwerk-ADB nach Neustart aus ist: Hinweis in der UI mit Anleitung.

### 5.3 Hue Entertainment API (v2)
- Registrierung an der Bridge mit `generateclientkey: true` → `username` (App-Key) + `clientkey` (PSK).
- Entertainment-Konfiguration über CLIP v2 (`/clip/v2/resource/entertainment_configuration`) inklusive **Kanälen mit Positionen** (x/y/z, -1…1). Gradient-Strips liefern mehrere Kanäle.
- Streaming starten: `PUT … {"action": "start"}`, dann DTLS 1.2 mit PSK auf **UDP 2100** (`TLS_PSK_WITH_AES_128_GCM_SHA256`), HueStream-v2-Pakete mit Konfigurations-ID und Farbe pro Kanal, ca. 50 Hz.

### 5.4 Hue Sync Box (lokale API)
- HTTPS-REST (`/api/v1`). Registrierung per `POST /api/v1/registrations` (Taste an der Box gedrückt halten) → Token.
- Steuerung per `PUT /api/v1/execution` (u. a. `syncActive`, `mode`, `hdmiSource`).
- Referenz: Home-Assistant-Integration „Philips Hue Play HDMI Sync Box“ / Bibliothek `aiohuesyncbox`.

### 5.5 Farbverarbeitung
- Letterbox-Erkennung über mehrere Frames, Balken nicht flackern lassen.
- Kanalposition → Bildregion am Rand (Tiefe konfigurierbar, z. B. 15 %).
- Mittelwert pro Region, optional dominante Farbe; Glättung (EMA), Min/Max-Helligkeit, Sättigungsanhebung.
- HDR-Profil (Gamma, Sättigung, Weißpunkt), später automatisch gewählt.

### 5.6 Android-TV-Besonderheiten
- Foreground Service mit Benachrichtigung; je nach Android-Version passenden `foregroundServiceType` wählen.
- Sony beendet Hintergrunddienste teils aggressiv: Akku-/Hintergrundoptimierung ausschließen, Watchdog im Service.
- Boot-Start per `BOOT_COMPLETED` (bei Google TV testen, ggf. verzögert).
- Ressourcen sparsam halten (TV-SoC, wenig RAM): keine Bildkodierung, kleine Puffer.
- **Andere Geräte:** Ob HDMI und Video in der Aufnahme landen, hängt vom Gerät ab (manche TVs legen HDMI/Video als
  Hardware-Overlay an der Aufnahme vorbei). Die App erkennt ein schwarzes Bild und meldet das im Status bzw. im Assistenten,
  statt still nichts zu tun. Streaming-Boxen haben keinen HDMI-Eingang, dort entfällt `hdmi`.
- Der A80K ist ein reines 32-Bit-System (`armeabi-v7a`); keine nativen 64-Bit-only-Bibliotheken verwenden.

## 6. Rahmenbedingungen

- **Sprache:** Kotlin (Capture-Helper in Java, damit das Shell-Jar ohne Kotlin-Laufzeit klein bleibt), Gradle (Kotlin DSL).
- **minSdk:** App 26 (Android 8, deckt praktisch alle Android-TV-Geräte ab), Helper 21. Der A80K hat Android 12 (SDK 31).
- **Module:** `app`, `capture-helper`, `core` (Farb- und Orchestrator-Logik ohne Android-Abhängigkeiten, gut testbar).
- **Installation:** per `adb install` (Sideload). Kein Play-Store-Release geplant.
- **Geheimnisse** (Bridge-Key, PSK, Sync-Box-Token) nur im App-Speicher (EncryptedSharedPreferences o. ä.), nie ins Repo.
- **Tests:** Unit-Tests für `color` (synthetische Frames, Letterbox) und `orchestrator` (gemockte Clients).

## 7. Phasen und Abnahmekriterien

| Phase | Inhalt | Fertig, wenn … |
|---|---|---|
| 0 | Restliche Infos sammeln (Abschnitt 2) | Android-Version, Activity-Namen und Profil-5-Test in `docs/phase0.md`. |
| 1 | Capture-Helper-Spike vom PC aus | Helper läuft per `adb shell app_process`, liefert Rohframes in Zielauflösung; auf dem PC als Bild gespeichert und plausibel (Plex, HDMI). |
| 2 | App-Grundgerüst + ADB-Selbstverbindung | App verbindet sich mit `localhost:5555`, startet den Helper selbst und empfängt Frames. |
| 3 | ColorEngine + HueStreamer | Plex-Film treibt die Hue-Lampen flüssig (Verzögerung subjektiv < ~150 ms), Letterbox wird ignoriert. |
| 4 | SourceDetector + SyncBoxClient + Orchestrator | Wechsel HDMI ↔ Plex schaltet automatisch und ohne Konflikt um. |
| 5 | PlaybackWatcher | Play/Pause/Stop in Plex wird lokal erkannt und schaltet Sync bzw. Ruhe-Szene wie konfiguriert. |
| 6 | Robustheit + UI | Startet nach TV-Neustart selbst, übersteht Standby; Einrichtungsassistent vollständig, Einstellungen und Statusanzeige. |
| 7 (optional) | Komfort | Automatisches HDR-Profil (z. B. anhand von Display-/HDR-Status über `dumpsys`), Profile pro App. |

## 8. Offene Fragen an Pascal

1. Restliche Phase-0-Infos (siehe Abschnitt 2).
2. ~~Welche Lampen sind im Entertainment-Bereich?~~ → Entschieden: Der Nutzer **wählt den Entertainment-Bereich in der App** (Einrichtungsassistent und Einstellungen). Lampen, Kanäle und Positionen liest die App aus der Bridge, nichts davon ist fest eingebaut.
3. Feste IPs für TV, Hue Bridge und Sync Box vergeben?
4. Gewünschtes Verhalten bei Pause und im Plex-Menü (Sync einfrieren, Ruhe-Szene oder weiterlaufen)?

## 9. Erste Aufgabe für Claude Code (erledigt am 26.11.2026, Plex-Test offen, siehe `docs/phase0.md`)

1. Repo-Struktur anlegen (`app/`, `capture-helper/`, `core/`, `docs/`), Gradle-Setup.
2. `docs/phase0.md` als Checkliste aus Abschnitt 2 erzeugen und die vorhandenen Ergebnisse eintragen.
3. **Phase 1 umsetzen:** Capture-Helper als eigenständiges Modul, Build-Skript zum Pushen und Starten per ADB vom PC, kleines PC-Skript zum Empfangen und Speichern der Frames.
4. Erst nach erfolgreichem Spike mit Phase 2 weitermachen.

## 10. Stand (26.11.2026)

| Phase | Stand |
|---|---|
| 0 | erledigt (DV-Profil-5-Test verschoben, keine Testdatei) |
| 1 | erledigt: Helper liefert 160×90 @ 30 fps von HDMI, Plex (HDR), Startbildschirm |
| 2 | **erledigt**: App verbindet sich per ADB mit `127.0.0.1:5555` (eigener Schlüssel, einmalige Freigabe), lädt den Helper aus ihren Assets hoch, startet ihn und empfängt Frames über `localabstract` durch den ADB-Tunnel. Läuft im Foreground Service auch im Hintergrund (HDMI im Vordergrund: 30 fps). |
| 3 | **technisch fertig, visuelle Abnahme offen**: Bridge-Suche (mDNS, Fallback discovery.meethue.com) und Kopplung im Assistenten; Schlüssel verschlüsselt (Android Keystore), Bridge-Zertifikat gepinnt. Bereichswahl mit Positionsskizze (CLIP v2). ColorEngine in `core` (Letterbox-Erkennung, Zonen je Kanal mit Normierung pro Bereich, Mittelwert in linearem Licht, Sättigung/Helligkeit/Gamma, Glättung im Sende-Takt) mit Unit-Tests. HueStreamer: DTLS 1.2 PSK (BouncyCastle) auf UDP 2100, HueStream v2, 50 Hz. Getestet: Stream zu „TV-Bereich“ (Gradient-Strip, 7 Kanäle, Positionen ±0,4) läuft stabil, auch mit Plex im Vordergrund. |

| 4 | **erledigt**: Zustandsmaschine in `core` (`Orchestrator`, 2 s Entprellung, Override, Tests). Quellenerkennung herstellerunabhängig: Vordergrund-App per `UsageStatsManager` (Berechtigung per ADB `appops`), TV-App = Paket, das Passthrough-Eingänge öffnet, HDMI/Tuner über aktive Session in `dumpsys tv_input` + `TvInputInfo.TYPE_HDMI`, Standby über `PowerManager.isInteractive`. Sync-Box-Client (Suche `_huesync._tcp`, Kopplung, `syncActive`), Übergabe: Box aus → warten bis Bereich frei → eigener Stream; Box wird bei eigener Aufnahme alle 5 s geprüft. Ohne erreichbare Box übernimmt AmbiSync HDMI selbst. UI: Sync-Box- und Quellen-Schritt im Assistenten, Quellen-Seite, Status mit Quelle und Override (Automatisch / Immer an / Aus). Getestet am A80K: HDMI → Sync Box, Plex → AmbiSync, zurück zu HDMI → Sync Box, beide auf „TV-Bereich“, ohne Konflikt. |

| 5 | **erledigt**: Verhalten je Situation einstellbar (Pause, Menü, nicht synchronisierte App, Fernseher aus): weiter synchronisieren / Licht halten / Zustand von vorher / aus / Hue-Szene. Wiedergabe-Erkennung über Media-Sessions, Rückfall auf den Audio-Player-Zustand der App (`dumpsys audio`: started / paused / idle), weil Plex nicht immer eine Session anlegt. Getestet: Pause → Licht gehalten, Plex-Menü → Sync, Standby → Zustand wiederhergestellt, Aufwachen → Sync läuft weiter. |
| 7 | **erledigt**: Farbprofile Standard / HDR / Ruhig mit eigenen Werten. HDR-Erkennung über den Video-Layer (`dumpsys SurfaceFlinger`, Dataspace BT2020 PQ/HLG, alle 3 s während AmbiSync synct) → Profil HDR; sonst Profil je App (Launcher standardmäßig „Ruhig“). Getestet mit HDR-Film in Plex: HDR10 erkannt, Profil HDR aktiv. |
| Extras | **gebaut, Oberflächen auf dem TV geprüft** (Wirkung von Schnitterkennung/„Kräftig“/Logo-Filter, Nachtmodus-Dimmung, DRM-Hinweis und Englisch noch nicht im Alltag getestet): Szenenwechsel-Erkennung (Licht springt bei harten Schnitten), Farbmodus „Kräftig“ (dominanter Farbton), Logo-Filter (statische helle Einblendungen werden ignoriert), Kalibrierung (Vollbild-Testfarben, R/G/B-Gain je Kanal), Nachtmodus (Zeitfenster, Dimmung), Spielmodus (Profil „Spiel“ ohne Glättung; Konsole per Eingangs-/CEC-Name erkannt oder je HDMI-Eingang erzwungen), DRM-Hinweis (Bild > 8 s schwarz bei laufender Wiedergabe), Englisch (Systemsprache ≠ Deutsch; `tr(de, en)` im Code). |
| 1.0.6–1.0.11 | Schnellmenü: Zeilen „Bereich“ und „Profil“ (Automatisch/fest, persistent), Hilfetext entfernt. „Verhalten“ als Drill-down (Liste → Auswahl an gleicher Stelle). Bereichswechsel während des Syncs: Zustand von vorher wird pro Lampe geführt („vor der ersten Berührung durch AmbiSync“), nur verlassene Lampen werden zurückgesetzt, Zurücksetzen erst nach Freigabe durch die Bridge. AmbiSync selbst im Vordergrund: Licht hält das letzte Bild der vorherigen Quelle (Profil bleibt), Farbänderungen wirken live darauf. |
| 1.0.12–1.0.18 | „Lichtsync“ heißt überall „AmbiSync“. Statusseite: oben nur Automatisch/Immer an/Aus, „Dienst beenden“ darunter (stellt die Lampen wieder her, nicht bei Sync Box); Zustand „Bereit“ direkt nach dem Start. Schnellere Quellenerkennung: Fensterwechsel aus dem Tasten-Dienst stoßen die Prüfung sofort an, Entprellung 0,7 s. DRM-Hinweis einmal pro App als eigener Hinweis mit AmbiSync-Symbol (abschaltbar unter Verhalten); An/Aus per Taste im gleichen Stil. Seite „Farbe“ ohne „Lampen jetzt“. |
| 1.0.19–1.0.26 | Seite „Farbe“: Profil-Buttons (Automatisch/Standard/HDR/Ruhig/Spiel) wählen das verwendete Profil, Regler gelten dafür. Seite „Quellen“: pro App, Startbildschirm, TV-Programm ◀ Aus/Standard/HDR/Ruhig/Spiel ▶; pro HDMI-Eingang ◀ Aus/Sync Box/Automatisch/Profile ▶ (Sync Box nur wenn gekoppelt, globaler Schalter entfernt). Konsolen-Erkennung AV-Receiver-tauglich (mehrere CEC-Geräte → nur Eingangsname). Scrollbalken auf langen Seiten. Assistent: Quellen nur HDMI/Startbildschirm/TV-Programm, kompakt. |
| 1.0.27–1.0.28 | Assistent: Banner-Logo auf der Willkommensseite, sichtbarer Fokus beim Öffnen aus dem Menü. Debugging-Schritt: Buttons „Geräteinfo öffnen“ / „Entwickleroptionen öffnen“, prüft alle 3 s und verbindet automatisch, sobald Port 5555 offen ist (Fall „ADB aus“ nicht auf dem TV getestet). Neue optionale Seite „Fernbedienung“: Tasten-Dienst wird per ADB eingeschaltet, Tasten direkt festlegen; Rückfall „Bedienungshilfen öffnen“ mit automatischer Erkennung. Hinweis: Geräte nur mit „Kabellosem Debugging“ (Pairing, wechselnder Port) werden noch nicht unterstützt. |
| 1.0.29–1.0.37 | Keine blauen Blitze in dunklen (HDR-)Szenen (Entsättigung nahe Schwarz). Lampenrollen je Kanal (Ambilight / Raumlicht / Aus, Raumlicht mit eigener Helligkeit und Glättung). Hauptmenü-Seite „Bereich“: OK öffnet die Bereichsseite mit „Diesen Bereich verwenden“, Skizze (von oben / von vorne, überlagerte Kanäle im Kreis) und Rollen. Kanal im Fokus leuchtet kurz auf; bei nicht verwendeten Bereichen über einen gedimmten Vorschau-Stream (Fallback „Identifizieren“, wenn die Sync Box steuert). Watchdog: beendet die Bridge den Stream (Status inactive), startet AmbiSync neu; ein gehaltenes Bild wird beim Neustart sofort gesendet (vorher blieben die Lampen weiß). Auf dem TV getestet; Raumlicht-Wirkung und Ausrichtung „von oben“ noch offen. |
| 1.0.38–1.0.39 | Bereichskacheln zeigen „AmbiSync aktiv“ / „Sync Box aktiv“ / „Sync aktiv“. Raumlicht-Einstellungen pro Bereich. Hinweis bei Bereichen ohne Positionen. Fremde Streamer (andere App auf dem Bereich) werden erkannt (eigene Streamer-Id gemerkt): AmbiSync übernimmt nicht von selbst, zeigt „Eine andere App steuert gerade die Lampen“, setzt fort, sobald der Bereich frei ist, oder übernimmt bei Moduswechsel. Assistent: Hinweis auf automatische Rollen; Debugging-Schritt als Checkliste (freischalten → einschalten → erlauben) mit einem Button für den nächsten Schritt, sofortiger Prüfung nach Rückkehr aus den Einstellungen, Hinweis auf fehlendes Netzwerk-Debugging, 60 s Zeitlimit für die Abfrage. Emulator Android TV 14 (AVD `AmbiSync_TV34`, `hw.keyboard = yes` nötig für Tasten): ADB-Ablauf inkl. „ADB aus“, englische Oberfläche und Bildaufnahme über `createVirtualDisplay` geprüft. |
| 1.0.40–1.0.41 | Gerätesuche: Rückfall Netzsuche (/24, Port 443, Antwort wird geprüft) für Bridge und Sync Box, danach IP-Eingabe (prüft erst beim Button; „Fertig“ schließt nur die Tastatur). Mehrere Sync Boxen: Auswahl. IP-Wechsel: gekoppelte Geräte werden an Kennung + Zertifikat wiedererkannt und die IP automatisch nachgeführt (max. 1×/min; ungetestet, da kein echter IP-Wechsel), unter Geräte zusätzlich „IP ändern“ ohne neue Kopplung. Nach dem Koppeln Fokus auf „Weiter“; Entkoppeln/Neu koppeln mit zweitem OK. Mehrere Bridges weiterhin nur eine gleichzeitig (Wechsel = neu koppeln). |
| 1.0.42 | Kabelloses Debugging (Android 11+, Geräte ohne Port 5555, z. B. Chromecast mit Google TV nach Android 14, Google TV Streamer, neuere TCL): libadb-android 3.1.1 (JitPack, Apache-2.0, eigene BouncyCastle ausgeschlossen) + Conscrypt. Einmal koppeln: Bedienungshilfe `PairingService` liest Code + Port aus dem Fenster „Mit Kopplungscode koppeln“ (Code gilt nur, solange das Fenster offen ist – geprüft), koppelt, schließt das Fenster, schaltet sich aus. Danach öffnet `AdbSelfClient.connect()` bei geschlossenem Port 5555 über TLS (Port per mDNS) mit `tcpip:5555` den klassischen Port; gleicher RSA-Schlüssel → keine zweite Abfrage. WRITE_SECURE_SETTINGS wird sich selbst erteilt, um nach Neustarts `adb_wifi_enabled` wieder einzuschalten (ungetestet). Kabelloses Debugging nur im WLAN (Android-Grenze). Assistent: eigene Checkliste für diesen Weg. Getestet im Handy-Emulator Android 14 (Testbuild mit Port 5566); TV-Oberfläche und echtes Gerät offen. Release ohne x86-TLS-Bibliotheken (14 MB). |
| 1.0.43–1.0.44 | Bridge-Zertifikat: erneuerte Zertifikate (z. B. nach Firmware-Update) werden akzeptiert, wenn von Signify signiert (`HueRootCa`: root-bridge, Hue Root CA 01) und auf die gekoppelte Bridge-ID ausgestellt. Fehleranzeige: `SyncController.problem` (Bridge alle 30 s geprüft) → roter Punkt im Menü, Meldung in Status und Schnellmenü. Ruckeln in Videos (SmartTube): Ursache war der dauerhafte Spiegel-Bildschirm (jede Aufnahme eines 4K-Videobilds kostet den Compositor ~40 ms, Sony A80K). Aufnahme jetzt per Einzel-Screenshot (`SurfaceControl.captureDisplay`, Rückfall: getakteter Spiegel), Rate zur Laufzeit per Steuerbyte: 5/s in Apps, 15/s auf Startbildschirm/HDMI/TV; Einstellung „Video schonen“. HDR-Abfrage (`dumpsys SurfaceFlinger`) nur nach Wiedergabe-/Quellenwechsel und alle 30 s. Gemessen: 30-fps-Video ohne Aussetzer, 60-fps-Video ~5 einzelne Aussetzer/s (vorher ~36). |
| 1.0.45 | Glättung nach Ideen aus LumaSync (MIT, github.com/Jeeesuuus/lumasync-hue-tcl-tv; dessen Root-/MediaTek-T653-Hardwareaufnahme ist auf dem Sony MT5895 nicht vorhanden und nicht übernommen): `ColorSmoother` mit Vorhersage zwischen Messungen (Alpha-Beta-Filter, Reset bei Sprüngen > 0,25, max. 250 ms Fortschreibung, danach letzte Messung) und zweistufigem Überblenden (1/5 schnell, 4/5 weich). 6 neue Tests. Auf dem TV: Plex 24p ohne Aussetzer; Licht wirkt ruhiger. |
| 1.0.46–1.0.47 | Plugin-System für Aufnahmequellen (`docs/plugins.md`, Englisch): Plugin = eigene App mit Dienst (Action `app.ambisync.plugin.FRAME_SOURCE`, Berechtigung `app.ambisync.permission.BIND_FRAME_SOURCE`, Meta-Daten api/label/priority). AmbiSync bindet den Dienst und übergibt per Binder-Aufruf (`app.ambisync.plugin.IFrameSource`, Code 1) ein Ende eines Socket-Paars; darüber Bildprotokoll wie beim Helfer (`docs/protocol.md`, jetzt Englisch, inkl. Raten-Steuerbyte). Abstrakte Sockets zwischen Apps verbietet SELinux (auf dem TV getestet). Rückfall auf eingebaute Aufnahme, nach 3 Fehlschlägen kein weiterer Versuch. Standard: eingebaut; Auswahl unter Geräte → Aufnahme und im Schnellmenü (Zeile nur mit installiertem Plugin). Beispiel `plugin-sample/` (Regenbogen-Testmuster). Root für Plugins nur über den Root-Manager, AmbiSync reicht keine ADB-Rechte weiter. Auf dem TV getestet: Plugin liefert, Standard nutzt eingebaut, Deinstallation ohne Folgen. |
| UI | Hauptmenü mit Seitenleiste (Status, Quellen, Verhalten, Farbe, Fernbedienung, Geräte, Einrichtung). Fernbedienungstasten über einen Accessibility-Dienst (per ADB aktiviert): Sync an/aus und Schnellmenü von rechts, auch während der Wiedergabe; bei HDMI über die Sync Box steuert das Menü Helligkeit/Intensität der Box (von Pascal getestet, inkl. HDMI-Umschaltung). |

| 6 | **erledigt**: Autostart über `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED` (nach Updates) und beim Binden des Tasten-Dienstes; Option „Automatisch starten“ (Status-Seite); „Lichtsync beenden“ verhindert den Autostart bis zum nächsten manuellen Start. Controller-Schleife fängt Fehler pro Durchlauf ab, Watchdog im Service startet einen hängenden Controller neu (Herzschlag > 60 s). Im Standby Abfrage alle 2 s statt 0,5 s. AmbiSync setzt sich per ADB auf die `deviceidle`-Ausnahmeliste. Getestet: Update ohne App-Start → Dienst läuft; `adb reboot` → Dienst startet von selbst und synct den Launcher; 10 min Standby → Prozess und Dienst leben durchgehend, Lampen wiederhergestellt, nach dem Aufwachen synct AmbiSync nach ~2 s weiter. |
Hinweis: Per ADB simulierte Tasten erreichen den AmbiSync-Tasten-Dienst nicht zuverlässig, weil Projectivy und
Hue Shortcuts (ebenfalls Accessibility-Dienste) davor hängen; echte Fernbedienungstasten funktionieren.

Geräte: Sync Box HSB1 (Firmware 3.6.0, API-Level 15) unter 192.168.10.30, nutzt ebenfalls „TV-Bereich“.
Hinweis Sync-Box-API: `appSecret` bei der Registrierung muss genau 32 Byte (Base64) sein, sonst Code 15 „Invalid Value“;
Code 16 „Invalid State“ heißt „Taste noch nicht gedrückt“.

Assistent: Schritte „Debugging freigeben“ und „Hue Bridge koppeln“ funktionieren, inklusive Statusanzeigen
(sucht / gefunden / Link-Taste drücken mit Countdown / verbunden). Statusseite mit Live-Vorschau der Aufnahme.
