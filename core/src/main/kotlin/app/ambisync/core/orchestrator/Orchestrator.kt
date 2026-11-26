package app.ambisync.core.orchestrator

/** What the TV currently shows. */
sealed interface Source {
    /** Screen off / standby. */
    data object Standby : Source

    /** A regular app (Plex, YouTube, launcher, ...). */
    data class App(val packageName: String) : Source

    /** An HDMI input shown through the TV input framework. */
    data class Hdmi(val inputId: String) : Source

    /** Broadcast TV (tuner) or an unknown TV input. */
    data class TvTuner(val inputId: String?) : Source
}

/** Who drives the entertainment area. Never more than one at a time. */
enum class Target {
    /** AmbiSync captures the picture and streams to the bridge. */
    Own,

    /** The Hue Sync Box syncs (HDMI only). */
    SyncBox,

    /** Nobody syncs. */
    Idle,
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
)

object Policy {
    fun decide(inputs: Inputs): Target = when {
        inputs.override == Override.Off -> Target.Idle
        inputs.source == Source.Standby -> Target.Idle
        inputs.override == Override.Auto && !inputs.sourceEnabled -> Target.Idle
        inputs.source is Source.Hdmi && inputs.syncBoxUsable -> Target.SyncBox
        else -> Target.Own
    }
}

/**
 * Debounces [Policy] decisions: a new target is only committed after it was desired continuously
 * for [debounceMs] (switching apps briefly passes through the launcher, for example).
 * The first decision, manual override changes and standby take effect immediately.
 */
class Orchestrator(private val debounceMs: Long = 2_000) {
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
