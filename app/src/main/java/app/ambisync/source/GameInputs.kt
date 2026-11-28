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

    /** Automatic console detection only (the per-input setting lives in SourceRules). */
    fun isGame(inputId: String): Boolean = names(inputId).any { GAME_NAMES.containsMatchIn(it) }

    /** HDMI port inputs (not the CEC device entries below them). */
    fun hdmiInputs(): List<HdmiInput> = runCatching {
        tv?.tvInputList.orEmpty()
            .filter { it.type == TvInputInfo.TYPE_HDMI && it.parentId == null }
            .map { HdmiInput(it.id, label(it)) }
            .sortedBy { it.label }
    }.getOrDefault(emptyList())

    /** The HDMI port an input belongs to (a CEC device entry maps to its port). */
    fun portOf(inputId: String): String =
        runCatching { tv?.getTvInputInfo(inputId)?.parentId }.getOrNull() ?: inputId

    /**
     * Names used for automatic console detection:
     * - the session runs on a specific CEC device: only that device's name,
     * - exactly one device behind the port: port label + that device,
     * - several devices (e.g. an AV receiver): only the port label (the user can rename the
     *   input, e.g. "PlayStation"), because the active device behind a receiver is not known.
     */
    fun names(inputId: String): List<String> = runCatching {
        val all = tv?.tvInputList.orEmpty()
        val self = all.firstOrNull { it.id == inputId } ?: return@runCatching emptyList()
        if (self.parentId != null) return@runCatching listOf(label(self))
        val children = all.filter { it.parentId == inputId }
        listOf(label(self)) + if (children.size == 1) listOf(label(children.single())) else emptyList()
    }.getOrDefault(emptyList())

    private fun label(info: TvInputInfo): String =
        (info.loadCustomLabel(context) ?: info.loadLabel(context))?.toString().orEmpty()

    private companion object {
        val GAME_NAMES = Regex("(?i)switch|nintendo|playstation|\\bps[345]\\b|xbox|steam ?deck|konsole|console|game")
    }
}
