package app.ambisync.source

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.PowerManager
import android.os.Process
import android.util.Log
import app.ambisync.adb.AdbSelfClient
import app.ambisync.core.orchestrator.Source
import dadb.Dadb

/**
 * Determines what the TV shows, without anything manufacturer specific:
 * - screen off → [Source.Standby]
 * - foreground app via UsageStatsManager (access granted to ourselves via ADB), fallback dumpsys
 * - if the foreground app is the system TV app (handles passthrough inputs), the active TV input
 *   session from `dumpsys tv_input` decides between HDMI and tuner.
 */
class SourceDetector(private val context: Context) : AutoCloseable {
    private val power = context.getSystemService(PowerManager::class.java)
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val tvInputs: TvInputManager? = context.getSystemService(TvInputManager::class.java)
    private val games = GameInputs(context)
    private var adb: Dadb? = null
    private var usageAccessRequested = false

    private var lastPackage: String? = null
    private var lastEventTime = System.currentTimeMillis() - 6 * 60 * 60 * 1000L

    /** Packages that display TV inputs (e.g. com.sony.dtv.tvx, com.google.android.tv). */
    val tvApps: Set<String> by lazy {
        val intent = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput("probe"))
        context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }

    fun detect(): Source {
        if (!power.isInteractive) return Source.Standby
        val pkg = foregroundPackage() ?: return Source.App("unknown")
        return if (pkg in tvApps) tvInputSource() else Source.App(pkg)
    }

    private fun foregroundPackage(): String? {
        if (!hasUsageAccess() && !usageAccessRequested) {
            usageAccessRequested = true
            runCatching { shell("appops set ${context.packageName} GET_USAGE_STATS allow") }
                .onFailure { Log.w(TAG, "Could not grant usage access", it) }
        }
        return if (hasUsageAccess()) fromUsageStats() else fromDumpsys()
    }

    private fun fromUsageStats(): String? {
        val now = System.currentTimeMillis()
        val events = usage.queryEvents(lastEventTime, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION") // ACTIVITY_RESUMED (API 29) has the same value as MOVE_TO_FOREGROUND.
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                lastPackage = event.packageName
            }
            lastEventTime = event.timeStamp + 1
        }
        return lastPackage ?: fromDumpsys()
    }

    private fun fromDumpsys(): String? {
        val out = shell("dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity'")
        return Regex("""\su\d+\s+([\w.]+)/""").find(out)?.groupValues?.get(1)?.also { lastPackage = it }
    }

    private fun tvInputSource(): Source {
        val out = runCatching { shell("dumpsys tv_input") }.getOrDefault("")
        val sessionBlock = out.substringAfter("sessionStateMap", "").substringBefore("mCallbacks")
        val inputIds = Regex("""inputId:\s*(\S+)""").findAll(sessionBlock).map { it.groupValues[1] }.distinct().toList()
        val hdmi = inputIds.firstOrNull { isHdmi(it) }
        return if (hdmi != null) Source.Hdmi(hdmi, games.isGame(hdmi)) else Source.TvTuner(inputIds.firstOrNull())
    }

    private fun isHdmi(inputId: String): Boolean {
        val type = runCatching { tvInputs?.getTvInputInfo(inputId)?.type }.getOrNull()
        if (type != null) return type == TvInputInfo.TYPE_HDMI
        return inputId.contains("hdmi", ignoreCase = true) || inputId.contains("external", ignoreCase = true)
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    /** Runs a shell command over the shared ADB connection (also used by the playback monitor). */
    fun shell(command: String): String {
        val connection = adb ?: AdbSelfClient(context).connect(socketTimeoutMs = 10_000).also { adb = it }
        return try {
            connection.shell(command).output
        } catch (e: Exception) {
            runCatching { connection.close() }
            adb = null
            throw e
        }
    }

    override fun close() {
        runCatching { adb?.close() }
        adb = null
    }

    private companion object {
        const val TAG = "AmbiSync"
    }
}
