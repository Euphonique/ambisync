package app.ambisync.remote

import app.ambisync.tr
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.KeyEvent
import app.ambisync.adb.AdbSelfClient
import app.ambisync.core.orchestrator.Override
import app.ambisync.service.SyncService
import app.ambisync.sync.LightState
import app.ambisync.sync.SyncController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a mapped remote key does. */
enum class KeyAction(val prefKey: String, private val de: String, private val en: String) {
    ToggleSync("toggle_key", "Sync an/aus", "Sync on/off"),
    QuickMenu("menu_key", "Schnellmenü", "Quick menu"),
    ;

    val title: String get() = tr(de, en)
}

/** Mapped remote keys, learn mode, and the sync toggle. */
object RemoteKeys {
    private val _learning = MutableStateFlow<KeyAction?>(null)
    /** While set, the next key press is stored for that action instead of being handled. */
    val learning: StateFlow<KeyAction?> = _learning.asStateFlow()

    private val _mapped = MutableStateFlow<Map<KeyAction, Int>>(emptyMap())
    val mapped: StateFlow<Map<KeyAction, Int>> = _mapped.asStateFlow()

    /** Keys that must never be captured: navigation would become unusable. */
    private val forbidden = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
    )

    fun load(context: Context) {
        val p = prefs(context)
        _mapped.value = KeyAction.entries.mapNotNull { a -> p.getInt(a.prefKey, -1).takeIf { it > 0 }?.let { a to it } }.toMap()
    }

    fun actionFor(keyCode: Int): KeyAction? = _mapped.value.entries.firstOrNull { it.value == keyCode }?.key

    fun startLearning(action: KeyAction) {
        _learning.value = action
    }

    fun cancelLearning() {
        _learning.value = null
    }

    /** Called by the service while learning. Returns true if the key was accepted. */
    fun learn(context: Context, keyCode: Int): Boolean {
        val action = _learning.value ?: return false
        if (keyCode in forbidden) return false
        val edit = prefs(context).edit()
        // One key, one action: remove the key from the other action.
        KeyAction.entries.filter { it != action && _mapped.value[it] == keyCode }.forEach { edit.remove(it.prefKey) }
        edit.putInt(action.prefKey, keyCode).apply()
        load(context)
        _learning.value = null
        return true
    }

    fun clear(context: Context, action: KeyAction) {
        prefs(context).edit().remove(action.prefKey).apply()
        load(context)
    }

    fun isForbidden(keyCode: Int) = keyCode in forbidden

    /** Toggles the sync. Returns a short text for user feedback. */
    fun toggle(context: Context): String {
        if (SyncController.state.value == LightState.Off) {
            SyncController.setOverride(context, Override.Auto)
            SyncService.start(context)
            return tr("Lichtsync an", "Light sync on")
        }
        return if (SyncController.override.value == Override.Off) {
            SyncController.setOverride(context, Override.Auto)
            tr("Lichtsync an", "Light sync on")
        } else {
            SyncController.setOverride(context, Override.Off)
            tr("Lichtsync aus", "Light sync off")
        }
    }

    fun keyName(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_PROG_RED -> tr("Rote Taste", "Red key")
        KeyEvent.KEYCODE_PROG_GREEN -> tr("Grüne Taste", "Green key")
        KeyEvent.KEYCODE_PROG_YELLOW -> tr("Gelbe Taste", "Yellow key")
        KeyEvent.KEYCODE_PROG_BLUE -> tr("Blaue Taste", "Blue key")
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").replace('_', ' ').lowercase()
            .replaceFirstChar { it.uppercase() }
    }

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.split(':').any { it.equals(component(context).flattenToString(), ignoreCase = true) }
    }

    /** Enables the accessibility service via ADB (keeps other enabled services). Blocking. */
    fun enableServiceViaAdb(context: Context) {
        AdbSelfClient(context).connect(socketTimeoutMs = 10_000).use { adb ->
            val current = adb.shell("settings get secure enabled_accessibility_services").output.trim()
                .takeUnless { it == "null" || it.isEmpty() }
            val me = component(context).flattenToString()
            val list = listOfNotNull(current).flatMap { it.split(':') }.filter { it.isNotBlank() && it != me } + me
            adb.shell("settings put secure enabled_accessibility_services ${list.joinToString(":")}")
            adb.shell("settings put secure accessibility_enabled 1")
        }
    }

    private fun component(context: Context) = ComponentName(context, RemoteKeyService::class.java)

    private fun prefs(context: Context) = context.getSharedPreferences("remote", Context.MODE_PRIVATE)
}
