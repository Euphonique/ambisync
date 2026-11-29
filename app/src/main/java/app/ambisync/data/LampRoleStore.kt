package app.ambisync.data

import android.content.Context
import app.ambisync.core.color.ChannelPosition
import app.ambisync.core.color.ChannelRole
import app.ambisync.core.color.RoomLightSettings

/** Role per channel of an entertainment area, and the shared room light settings. */
class LampRoleStore(context: Context) {
    private val prefs = context.getSharedPreferences("lamps", Context.MODE_PRIVATE)

    /** Stored role, or the suggestion from the lamp's position. */
    fun role(areaId: String, channel: ChannelPosition): ChannelRole =
        prefs.getString("$areaId:${channel.id}", null)?.let { runCatching { ChannelRole.valueOf(it) }.getOrNull() }
            ?: ChannelRole.suggest(channel)

    fun roles(areaId: String, channels: List<ChannelPosition>): Map<Int, ChannelRole> =
        channels.associate { it.id to role(areaId, it) }

    fun setRole(areaId: String, channelId: Int, role: ChannelRole) =
        prefs.edit().putString("$areaId:$channelId", role.name).apply()

    var room: RoomLightSettings
        get() {
            val d = RoomLightSettings()
            return RoomLightSettings(
                brightness = prefs.getFloat("room.brightness", d.brightness),
                smoothingMs = prefs.getFloat("room.smoothing_ms", d.smoothingMs),
            )
        }
        set(value) = prefs.edit()
            .putFloat("room.brightness", value.brightness)
            .putFloat("room.smoothing_ms", value.smoothingMs)
            .apply()
}
