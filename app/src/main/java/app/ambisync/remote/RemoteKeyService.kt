package app.ambisync.remote

import app.ambisync.tr
import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import app.ambisync.quick.QuickPanel
import app.ambisync.service.SyncService

/**
 * Listens for the mapped remote keys system-wide: toggles the sync or opens the quick menu.
 * Only mapped keys (and navigation while the quick menu is open) are consumed; no screen content is read.
 */
class RemoteKeyService : AccessibilityService() {
    private var panel: QuickPanel? = null

    override fun onServiceConnected() {
        RemoteKeys.load(this)
        panel = QuickPanel(this).also { it.prewarm() }
        app.ambisync.quick.NoticeOverlay.instance = app.ambisync.quick.NoticeOverlay(this)
        // The system binds this service early after boot; use that as an additional autostart path.
        SyncService.startIfEnabled(this)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (RemoteKeys.learning.value != null) {
            if (RemoteKeys.isForbidden(code)) return false
            if (event.action == KeyEvent.ACTION_UP) RemoteKeys.learn(this, code)
            return true
        }

        val action = RemoteKeys.actionFor(code)
        val quick = panel
        if (quick != null && quick.isShowing) {
            // The menu key closes the menu again.
            if (action == KeyAction.QuickMenu) {
                if (event.action == KeyEvent.ACTION_UP) quick.hide()
                return true
            }
            return quick.onKey(event)
        }

        if (action == null) return false
        // Consume down and up; act once on release.
        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
            when (action) {
                KeyAction.ToggleSync -> {
                    val message = try {
                        RemoteKeys.toggle(this)
                    } catch (e: Exception) {
                        Log.w("AmbiSync", "Toggle failed", e)
                        tr("AmbiSync: Umschalten fehlgeschlagen", "AmbiSync: toggling failed")
                    }
                    app.ambisync.quick.NoticeOverlay.show(this, message)
                }
                KeyAction.QuickMenu -> try {
                    quick?.show() ?: Log.w("AmbiSync", "Quick panel not ready")
                } catch (e: Exception) {
                    Log.e("AmbiSync", "Quick panel failed", e)
                }
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Another window came to the front: let the controller re-check the source immediately.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName != packageName) {
            app.ambisync.sync.SyncController.poke()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        panel?.dispose()
        app.ambisync.quick.NoticeOverlay.instance?.dispose()
        app.ambisync.quick.NoticeOverlay.instance = null
        super.onDestroy()
    }
}
