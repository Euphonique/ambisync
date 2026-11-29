package app.ambisync.data

import android.content.Context
import app.ambisync.core.color.ChannelPosition
import app.ambisync.core.color.ChannelRole
import app.ambisync.core.color.RoomLightSettings

/** Role per channel of an entertainment area, and the room light settings per area. */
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

    /** Room light settings of [areaId]; falls back to the former shared values (until 1.0.37). */
    fun room(areaId: String): RoomLightSettings {
        val d = RoomLightSettings()
        val brightness = prefs.getFloat("room.brightness", d.brightness)
        val smoothing = prefs.getFloat("room.smoothing_ms", d.smoothingMs)
        return RoomLightSettings(
            brightness = prefs.getFloat("$areaId:room.brightness", brightness),
            smoothingMs = prefs.getFloat("$areaId:room.smoothing_ms", smoothing),
        )
    }

    fun setRoom(areaId: String, value: RoomLightSettings) = prefs.edit()
        .putFloat("$areaId:room.brightness", value.brightness)
        .putFloat("$areaId:room.smoothing_ms", value.smoothingMs)
        .apply()
}
