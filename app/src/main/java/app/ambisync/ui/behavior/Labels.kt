package app.ambisync.ui.behavior

import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Playback
import app.ambisync.core.orchestrator.Situation

fun Situation.title(): String = when (this) {
    Situation.Paused -> "Pause"
    Situation.Stopped -> "Wiedergabe beendet / Menü"
    Situation.NotSynced -> "Nicht synchronisierte App"
    Situation.Standby -> "Fernseher aus"
}

fun Situation.explanation(): String = when (this) {
    Situation.Paused -> "Wenn ein Film oder Video pausiert wird."
    Situation.Stopped -> "Wenn die Wiedergabe endet und die App ihr Menü zeigt (z. B. Plex)."
    Situation.NotSynced -> "Wenn eine App läuft, die unter „Quellen“ ausgeschaltet ist, oder der Sync per „Aus“ bzw. Fernbedienungstaste gestoppt ist."
    Situation.Standby -> "Wenn der Fernseher ausgeschaltet wird."
}

/** Actions offered for a situation ("weiter synchronisieren" only makes sense while the app is shown). */
fun Situation.options(): List<LightAction> = buildList {
    if (this@options == Situation.Paused || this@options == Situation.Stopped) add(LightAction.Sync)
    add(LightAction.Hold)
    add(LightAction.Restore)
    add(LightAction.Off)
}

fun LightAction.label(): String = when (this) {
    LightAction.Sync -> "Weiter synchronisieren"
    LightAction.Hold -> "Licht so lassen"
    LightAction.Restore -> "Zustand von vorher wiederherstellen"
    LightAction.Off -> "Licht aus"
    is LightAction.Scene -> "Szene „$name“"
}

fun Playback.label(): String = when (this) {
    Playback.Playing -> "spielt"
    Playback.Paused -> "pausiert"
    Playback.Stopped -> "gestoppt / Menü"
    Playback.Unknown -> "–"
}
