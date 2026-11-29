package app.ambisync.hue

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class HueScene(val id: String, val name: String, val groupName: String?)

/**
 * Regular (non-streaming) light control via CLIP v2: snapshot / restore, switch off, scenes.
 * Only valid while no entertainment stream holds the lights.
 */
class HueLights(private val bridge: PairedBridge) {
    private val client = bridge.client()

    /**
     * Captures the current state of [lightIds] as ready-to-send restore bodies (JSON object
     * lightId → PUT body). Gradient lights keep their gradient points.
     */
    fun snapshot(lightIds: List<String>): JSONObject {
        val result = JSONObject()
        for (id in lightIds) {
            runCatching {
                val light = JSONObject(get("/clip/v2/resource/light/$id")).getJSONArray("data").getJSONObject(0)
                result.put(id, restoreBody(light))
            }.onFailure { Log.w(TAG, "Snapshot of light $id failed", it) }
        }
        return result
    }

    fun restore(snapshot: JSONObject) {
        snapshot.keys().forEach { id ->
            runCatching { put("/clip/v2/resource/light/$id", snapshot.getJSONObject(id).toString()) }
                .onFailure { Log.w(TAG, "Restore of light $id failed", it) }
            Thread.sleep(PACING_MS)
        }
    }

    fun switchOff(lightIds: List<String>) {
        lightIds.forEach { id ->
            runCatching { put("/clip/v2/resource/light/$id", """{"on":{"on":false}}""") }
                .onFailure { Log.w(TAG, "Switching off light $id failed", it) }
            Thread.sleep(PACING_MS)
        }
    }

    fun scenes(): List<HueScene> {
        val groupNames = HashMap<String, String>()
        for (type in listOf("room", "zone")) {
            runCatching {
                val data = JSONObject(get("/clip/v2/resource/$type")).getJSONArray("data")
                for (i in 0 until data.length()) {
                    val o = data.getJSONObject(i)
                    groupNames[o.getString("id")] = o.optJSONObject("metadata")?.optString("name").orEmpty()
                }
            }
        }
        val data = JSONObject(get("/clip/v2/resource/scene")).getJSONArray("data")
        return (0 until data.length()).map { i ->
            val o = data.getJSONObject(i)
            HueScene(
                id = o.getString("id"),
                name = o.optJSONObject("metadata")?.optString("name").orEmpty(),
                groupName = o.optJSONObject("group")?.optString("rid")?.let { groupNames[it] },
            )
        }.sortedWith(compareBy({ it.groupName ?: "" }, { it.name }))
    }

    /**
     * Lets the lamp behind an entertainment service blink ("identify"), without streaming.
     * Used to show which lamp a channel is when the area is not being streamed to.
     */
    fun identify(entertainmentServiceId: String) {
        val device = JSONObject(get("/clip/v2/resource/entertainment/$entertainmentServiceId"))
            .getJSONArray("data").getJSONObject(0).optJSONObject("owner")?.optString("rid")
            ?.takeIf { it.isNotEmpty() } ?: return
        put("/clip/v2/resource/device/$device", """{"identify":{"action":"identify"}}""")
    }

    fun recallScene(sceneId: String) {
        put("/clip/v2/resource/scene/$sceneId", """{"recall":{"action":"active"}}""")
    }

    private fun get(path: String) = client.request("GET", path, appKey = bridge.appKey)
    private fun put(path: String, body: String) = client.request("PUT", path, body, bridge.appKey)

    companion object {
        private const val TAG = "AmbiSync"

        /** The bridge accepts about 10 light commands per second. */
        private const val PACING_MS = 120L

        internal fun restoreBody(light: JSONObject): JSONObject {
            val on = light.optJSONObject("on")?.optBoolean("on") ?: true
            val body = JSONObject().put("on", JSONObject().put("on", on))
            if (!on) return body

            light.optJSONObject("dimming")?.optDouble("brightness")?.takeUnless { it.isNaN() }?.let {
                body.put("dimming", JSONObject().put("brightness", it))
            }
            val gradientPoints = light.optJSONObject("gradient")?.optJSONArray("points")
            val ct = light.optJSONObject("color_temperature")
            val mirek = ct?.opt("mirek")
            when {
                gradientPoints != null && gradientPoints.length() > 0 -> {
                    val points = JSONArray()
                    for (i in 0 until gradientPoints.length()) {
                        val xy = gradientPoints.getJSONObject(i).optJSONObject("color")?.optJSONObject("xy") ?: continue
                        points.put(JSONObject().put("color", JSONObject().put("xy", xy)))
                    }
                    body.put("gradient", JSONObject().put("points", points))
                }
                // In colour-temperature mode the bridge reports a valid mirek, in xy mode mirek is null.
                ct != null && ct.optBoolean("mirek_valid") && mirek is Number ->
                    body.put("color_temperature", JSONObject().put("mirek", mirek.toInt()))
                light.optJSONObject("color")?.optJSONObject("xy") != null ->
                    body.put("color", JSONObject().put("xy", light.getJSONObject("color").getJSONObject("xy")))
            }
            return body
        }
    }
}
