package app.ambisync.core.orchestrator

/** What the TV currently shows. */
sealed interface Source {
    /** Screen off / standby. */
    data object Standby : Source

    /** A regular app (Plex, YouTube, launcher, ...). */
    data class App(val packageName: String) : Source

    /** An HDMI input shown through the TV input framework; [isGame] if a game console is connected. */
    data class Hdmi(val inputId: String, val isGame: Boolean = false) : Source

    /** Broadcast TV (tuner) or an unknown TV input. */
    data class TvTuner(val inputId: String?) : Source
}

/** Playback state of the foreground app, from its media session. */
enum class Playback {
    Playing,
    Paused,

    /** Session exists but nothing plays (e.g. Plex menu after stopping a film). */
    Stopped,

    /** App has no media session: treated like playing. */
    Unknown,
}

/** Situations in which the lights are not simply following the picture. */
enum class Situation {
    /** Playback paused. */
    Paused,

    /** Playback ended, app shows its menu. */
    Stopped,

    /** Another app / home screen that is not synchronised, or override "Off". */
    NotSynced,

    /** TV switched off. */
    Standby,
}

/** What the lights do in a [Situation]. */
sealed interface LightAction {
    /** Keep following the picture (only meaningful for [Situation.Paused] / [Situation.Stopped]). */
    data object Sync : LightAction

    /** Leave the lights exactly as they are right now. */
    data object Hold : LightAction

    /** Restore the state the lights had before syncing started. */
    data object Restore : LightAction

    /** Switch the lights of the area off. */
    data object Off : LightAction

    /** Recall a Hue scene. */
    data class Scene(val id: String, val name: String) : LightAction
}

data class Behavior(
    val paused: LightAction = LightAction.Hold,
    val stopped: LightAction = LightAction.Sync,
    val notSynced: LightAction = LightAction.Restore,
    val standby: LightAction = LightAction.Restore,
) {
    fun actionFor(situation: Situation): LightAction = when (situation) {
        Situation.Paused -> paused
        Situation.Stopped -> stopped
        Situation.NotSynced -> notSynced
        Situation.Standby -> standby
    }
}

/** Who drives the entertainment area. Never more than one at a time. */
sealed interface Target {
    /** AmbiSync captures and streams; [frozen] keeps sending the last colours without updating. */
    data class Own(val frozen: Boolean = false) : Target

    /** The Hue Sync Box syncs (HDMI only). */
    data object SyncBox : Target

    /** Nobody streams; the lights get [action] (never [LightAction.Sync]). */
    data class Idle(val situation: Situation, val action: LightAction) : Target
}

/** Manual override from the UI. */
enum class Override { Auto, AlwaysOn, Off }

data class Inputs(
    val source: Source,
    /** Whether the user wants this source synchronised (per app / per input type). */
    val sourceEnabled: Boolean,
    /** A Sync Box is set up, enabled and currently believed to be reachable. */
    val syncBoxUsable: Boolean,
    val override: Override = Override.Auto,
    val playback: Playback = Playback.Unknown,
    val behavior: Behavior = Behavior(),
)

object Policy {
    fun decide(inputs: Inputs): Target {
        val b = inputs.behavior
        return when {
            inputs.source == Source.Standby -> idle(Situation.Standby, b)
            inputs.override == Override.Off -> idle(Situation.NotSynced, b)
            inputs.override == Override.Auto && !inputs.sourceEnabled -> idle(Situation.NotSynced, b)
            inputs.source is Source.Hdmi && inputs.syncBoxUsable -> Target.SyncBox
            inputs.playback == Playback.Paused -> own(Situation.Paused, b)
            inputs.playback == Playback.Stopped -> own(Situation.Stopped, b)
            else -> Target.Own()
        }
    }

    /** Own capture in a playback situation, depending on the configured action. */
    private fun own(situation: Situation, b: Behavior): Target = when (val action = b.actionFor(situation)) {
        LightAction.Sync -> Target.Own()
        LightAction.Hold -> Target.Own(frozen = true)
        else -> Target.Idle(situation, action)
    }

    private fun idle(situation: Situation, b: Behavior): Target {
        val action = b.actionFor(situation)
        return Target.Idle(situation, if (action == LightAction.Sync) LightAction.Hold else action)
    }
}

/**
 * Debounces [Policy] decisions: a new target is only committed after it was desired continuously
 * for [debounceMs] (short detours, e.g. an app briefly passing through a non-synced screen).
 * 0.7 s is enough since the home screen is synchronised by default and no longer causes switches.
 * The first decision, manual override changes and standby take effect immediately.
 */
class Orchestrator(private val debounceMs: Long = 700) {
    var target: Target? = null
        private set

    private var pending: Target? = null
    private var pendingSince = 0L
    private var lastOverride: Override? = null

    /** Returns the new target if it changed, otherwise null. */
    fun update(inputs: Inputs, nowMs: Long): Target? {
        val desired = Policy.decide(inputs)
        val overrideChanged = lastOverride != null && inputs.override != lastOverride
        lastOverride = inputs.override

        if (desired == target) {
            pending = null
            return null
        }
        val immediate = target == null || overrideChanged || inputs.source == Source.Standby
        if (!immediate) {
            if (desired != pending) {
                pending = desired
                pendingSince = nowMs
                return null
            }
            if (nowMs - pendingSince < debounceMs) return null
        }
        pending = null
        target = desired
        return desired
    }

    /** Forces re-evaluation from scratch, e.g. after the service restarted. */
    fun reset() {
        target = null
        pending = null
        lastOverride = null
    }
}
