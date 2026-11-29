package app.ambisync.adb

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.ambisync.MainActivity
import app.ambisync.quick.NoticeOverlay
import app.ambisync.tr
import kotlin.concurrent.thread

/**
 * Reads the six-digit code and the port from the system's "Pair device with pairing code" window
 * and pairs AmbiSync with it (the code is only valid while that window is open, and on a TV there
 * is no way to type it into another app meanwhile). Needed once, only on devices with "wireless
 * debugging"; switches itself off after pairing. Reads nothing else.
 */
class PairingService : AccessibilityService() {
    @Volatile private var busy = false
    private var lastAttempt = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (busy || WirelessAdb.isPaired(this)) return
        val root = rootInActiveWindow ?: return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        // The pairing window shows the code (6 digits) and "IP address & port" (e.g. 192.168.1.20:37005).
        val code = texts.firstOrNull { CODE.matches(it) } ?: return
        val port = texts.firstNotNullOfOrNull { ADDRESS.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: return
        val attempt = "$code:$port"
        if (attempt == lastAttempt) return
        lastAttempt = attempt
        busy = true
        thread(name = "ambisync-pairing") {
            val ok = WirelessAdb.pair(this, port, code)
            busy = false
            if (ok) {
                NoticeOverlay.show(this, tr("AmbiSync ist gekoppelt ✓", "AmbiSync is paired ✓"))
                // Close the pairing window and return to the setup.
                performGlobalAction(GLOBAL_ACTION_BACK)
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                disableSelf()
            } else {
                Log.w("AmbiSync", "Pairing with code from the pairing window failed")
            }
        }
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 30 || out.size > 200) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, out, depth + 1) }
    }

    override fun onInterrupt() {}

    private companion object {
        val CODE = Regex("""^\d{6}$""")
        val ADDRESS = Regex("""\d{1,3}(?:\.\d{1,3}){3}:(\d{2,5})""")
    }
}
