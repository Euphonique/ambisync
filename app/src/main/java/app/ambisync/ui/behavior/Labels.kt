package app.ambisync.ui.behavior

import app.ambisync.tr
import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Playback
import app.ambisync.core.orchestrator.Situation

fun Situation.title(): String = when (this) {
    Situation.Paused -> "Pause"
    Situation.Stopped -> tr("Wiedergabe beendet / Menü", "Playback ended / menu")
    Situation.NotSynced -> tr("Nicht synchronisierte App", "App not synced")
    Situation.Standby -> tr("Fernseher aus", "TV off")
}

fun Situation.explanation(): String = when (this) {
    Situation.Paused -> tr("Wenn ein Film oder Video pausiert wird.", "When a film or video is paused.")
    Situation.Stopped -> tr("Wenn die Wiedergabe endet und die App ihr Menü zeigt (z. B. Plex).", "When playback ends and the app shows its menu (e.g. Plex).")
    Situation.NotSynced -> tr("Wenn eine App läuft, die unter „Quellen“ ausgeschaltet ist, oder der Sync per „Aus“ bzw. Fernbedienungstaste gestoppt ist.", "When an app runs that is switched off under “Sources”, or sync was stopped via “Off” or the remote key.")
    Situation.Standby -> tr("Wenn der Fernseher ausgeschaltet wird.", "When the TV is switched off.")
}

/** Actions offered for a situation ("weiter synchronisieren" only makes sense while the app is shown). */
fun Situation.options(): List<LightAction> = buildList {
    if (this@options == Situation.Paused || this@options == Situation.Stopped) add(LightAction.Sync)
    add(LightAction.Hold)
    add(LightAction.Restore)
    add(LightAction.Off)
}

fun LightAction.label(): String = when (this) {
    LightAction.Sync -> tr("Weiter synchronisieren", "Keep syncing")
    LightAction.Hold -> tr("Licht so lassen", "Leave lights as they are")
    LightAction.Restore -> tr("Zustand von vorher wiederherstellen", "Restore previous state")
    LightAction.Off -> tr("Licht aus", "Lights off")
    is LightAction.Scene -> tr("Szene „$name“", "Scene “$name”")
}

fun Playback.label(): String = when (this) {
    Playback.Playing -> tr("spielt", "playing")
    Playback.Paused -> tr("pausiert", "paused")
    Playback.Stopped -> tr("gestoppt / Menü", "stopped / menu")
    Playback.Unknown -> "–"
}
