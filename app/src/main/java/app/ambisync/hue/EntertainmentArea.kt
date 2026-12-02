package app.ambisync.hue

import app.ambisync.core.color.ChannelPosition
import org.json.JSONObject

/** An entertainment configuration ("Entertainment-Bereich") as returned by CLIP v2. */
data class EntertainmentArea(
    val id: String,
    val name: String,
    /** e.g. "screen", "monitor", "music", "3dspace", "other" */
    val type: String,
    /** "active" while someone (Sync Box, Hue Sync, AmbiSync) is streaming to it. */
    val status: String,
    val lightCount: Int,
    val channels: List<ChannelPosition>,
    /** CLIP v2 ids of the lights in this area. */
    val lightIds: List<String> = emptyList(),
    /** Channel id → CLIP v2 id of the entertainment service behind it (to find the lamp). */
    val channelServices: Map<Int, String> = emptyMap(),
    /** Id of the application streaming right now (only while [status] is "active"). */
    val activeStreamer: String? = null,
) {
    /** All channels at (nearly) the same spot: the area has no real positions (e.g. made by a music app). */
    val withoutPositions: Boolean
        get() = channels.size > 1 && channels.map { Math.round(it.x * 20) to Math.round(it.y * 20) to Math.round(it.z * 20) }.distinct().size == 1

    companion object {
        fun parseList(json: String): List<EntertainmentArea> {
            val data = JSONObject(json).optJSONArray("data") ?: return emptyList()
            return (0 until data.length()).map { i ->
                val o = data.getJSONObject(i)
                val channels = o.optJSONArray("channels")
                EntertainmentArea(
                    id = o.getString("id"),
                    name = o.optJSONObject("metadata")?.optString("name").orEmpty().ifEmpty { "Bereich ${i + 1}" },
                    type = o.optString("configuration_type"),
                    status = o.optString("status"),
                    activeStreamer = o.optJSONObject("active_streamer")?.optString("rid")?.takeIf { it.isNotEmpty() },
                    lightCount = o.optJSONArray("light_services")?.length() ?: 0,
                    lightIds = o.optJSONArray("light_services")?.let { ls ->
                        (0 until ls.length()).mapNotNull { ls.optJSONObject(it)?.optString("rid")?.takeIf { id -> id.isNotEmpty() } }
                    } ?: emptyList(),
                    channelServices = if (channels == null) emptyMap() else (0 until channels.length()).mapNotNull { c ->
                        val ch = channels.getJSONObject(c)
                        val rid = ch.optJSONArray("members")?.optJSONObject(0)?.optJSONObject("service")?.optString("rid")
                        rid?.takeIf { it.isNotEmpty() }?.let { ch.getInt("channel_id") to it }
                    }.toMap(),
                    channels = if (channels == null) emptyList() else (0 until channels.length()).map { c ->
                        val ch = channels.getJSONObject(c)
                        val pos = ch.optJSONObject("position") ?: JSONObject()
                        ChannelPosition(ch.getInt("channel_id"), pos.optDouble("x", 0.0), pos.optDouble("y", 0.0), pos.optDouble("z", 0.0))
                    },
                )
            }
        }
    }
}

fun HueBridgeClient.entertainmentAreas(appKey: String): List<EntertainmentArea> =
    EntertainmentArea.parseList(request("GET", "/clip/v2/resource/entertainment_configuration", appKey = appKey))

/** Starts or stops streaming mode for an area (must be "start"ed before DTLS packets are accepted). */
fun HueBridgeClient.setStreaming(appKey: String, areaId: String, active: Boolean) {
    val body = """{"action":"${if (active) "start" else "stop"}"}"""
    request("PUT", "/clip/v2/resource/entertainment_configuration/$areaId", body, appKey)
}

fun PairedBridge.client() = HueBridgeClient(ip, certSha256.ifEmpty { null }, id)
