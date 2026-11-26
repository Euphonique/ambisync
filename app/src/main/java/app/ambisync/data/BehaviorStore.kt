package app.ambisync.data

import android.content.Context
import app.ambisync.core.orchestrator.Behavior
import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Situation

/** Persists what the lights do per [Situation]. */
class BehaviorStore(context: Context) {
    private val prefs = context.getSharedPreferences("behavior", Context.MODE_PRIVATE)

    fun load(): Behavior {
        val d = Behavior()
        return Behavior(
            paused = read(Situation.Paused, d.paused),
            stopped = read(Situation.Stopped, d.stopped),
            notSynced = read(Situation.NotSynced, d.notSynced),
            standby = read(Situation.Standby, d.standby),
        )
    }

    fun save(situation: Situation, action: LightAction) {
        val e = prefs.edit()
        val key = situation.name
        when (action) {
            is LightAction.Scene -> e.putString(key, "scene").putString("$key.id", action.id).putString("$key.name", action.name)
            else -> e.putString(key, action.javaClass.simpleName.lowercase())
        }
        e.apply()
    }

    private fun read(situation: Situation, default: LightAction): LightAction {
        val key = situation.name
        return when (prefs.getString(key, null)) {
            "sync" -> LightAction.Sync
            "hold" -> LightAction.Hold
            "restore" -> LightAction.Restore
            "off" -> LightAction.Off
            "scene" -> {
                val id = prefs.getString("$key.id", null) ?: return default
                LightAction.Scene(id, prefs.getString("$key.name", "") ?: "")
            }
            else -> default
        }
    }
}
