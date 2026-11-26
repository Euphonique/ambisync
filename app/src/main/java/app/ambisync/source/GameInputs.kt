package app.ambisync.source

import android.content.Context
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

/**
 * Which HDMI inputs carry a game console. Automatic detection by the input's label and the
 * names of HDMI-CEC devices behind it (e.g. "Nintendo Switch", "PlayStation 5"); can be forced
 * per input in the sources settings.
 */
class GameInputs(private val context: Context) {
    enum class Mode { Auto, On, Off }

    data class HdmiInput(val id: String, val label: String)

    private val prefs = context.getSharedPreferences("sources", Context.MODE_PRIVATE)
    private val tv: TvInputManager? = context.getSystemService(TvInputManager::class.java)

    fun mode(inputId: String): Mode =
        runCatching { Mode.valueOf(prefs.getString("game:$inputId", Mode.Auto.name)!!) }.getOrDefault(Mode.Auto)

    fun setMode(inputId: String, mode: Mode) = prefs.edit().putString("game:$inputId", mode.name).apply()

    fun isGame(inputId: String): Boolean = when (mode(inputId)) {
        Mode.On -> true
        Mode.Off -> false
        Mode.Auto -> names(inputId).any { GAME_NAMES.containsMatchIn(it) }
    }

    /** HDMI port inputs (not the CEC device entries below them). */
    fun hdmiInputs(): List<HdmiInput> = runCatching {
        tv?.tvInputList.orEmpty()
            .filter { it.type == TvInputInfo.TYPE_HDMI && it.parentId == null }
            .map { HdmiInput(it.id, label(it)) }
            .sortedBy { it.label }
    }.getOrDefault(emptyList())

    /** Label of the input itself plus all devices connected to it. */
    fun names(inputId: String): List<String> = runCatching {
        val all = tv?.tvInputList.orEmpty()
        val self = all.firstOrNull { it.id == inputId }
        val parent = self?.parentId
        // The session may run on a CEC device entry: then also look at its port and siblings.
        val related = all.filter { it.id == inputId || it.parentId == inputId || (parent != null && (it.id == parent || it.parentId == parent)) }
        related.map { label(it) }
    }.getOrDefault(emptyList())

    private fun label(info: TvInputInfo): String =
        (info.loadCustomLabel(context) ?: info.loadLabel(context))?.toString().orEmpty()

    private companion object {
        val GAME_NAMES = Regex("(?i)switch|nintendo|playstation|\\bps[345]\\b|xbox|steam ?deck|konsole|console|game")
    }
}
