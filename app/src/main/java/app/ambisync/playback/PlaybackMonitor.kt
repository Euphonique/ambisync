package app.ambisync.playback

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import app.ambisync.core.orchestrator.Playback

/**
 * Playback state per app (no Plex webhooks / Plex Pass needed):
 * 1. active media sessions, if the app publishes one;
 * 2. otherwise the app's audio players from `dumpsys audio` (started / paused). Plex, for example,
 *    does not always publish a media session, but its AudioTrack reliably reports pause.
 * Apps that were seen playing and then have neither report [Playback.Stopped] (e.g. Plex menu).
 */
class PlaybackMonitor(private val context: Context, private val shell: (String) -> String) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, MediaListenerService::class.java)
    private val seenWithSession = HashSet<String>()
    /** Last audio-based result per app; reused when a query fails, so a hiccup is not "stopped". */
    private val lastAudio = HashMap<String, Playback>()
    private var grantRequested = false

    fun playbackOf(packageName: String): Playback {
        val states = try {
            sessions.getActiveSessions(listener).filter { it.packageName == packageName }.map { it.playbackState?.state }
        } catch (e: SecurityException) {
            requestGrant()
            return fromDumpsys(packageName)
        }
        if (states.isNotEmpty()) {
            seenWithSession += packageName
            return states.map { map(it) }.minBy { it.ordinal }
        }
        fromAudio(packageName)?.let { return it }
        return if (packageName in seenWithSession) Playback.Stopped else Playback.Unknown
    }

    /** Audio player states of the app, or null if it has no players. */
    private fun fromAudio(packageName: String): Playback? {
        val uid = runCatching { context.packageManager.getApplicationInfo(packageName, 0).uid }.getOrNull() ?: return null
        val out = runCatching { shell("dumpsys audio | grep 'AudioPlaybackConfiguration' | grep 'u/pid:$uid/'") }.getOrNull()
            ?: return lastAudio[packageName]
        val states = Regex("""state:(\w+)""").findAll(out).map { it.groupValues[1] }.toList()
        if (states.isEmpty()) {
            lastAudio.remove(packageName)
            return null
        }
        seenWithSession += packageName
        return when {
            "started" in states -> Playback.Playing
            // "idle": player kept but inactive, e.g. a paused video after the app was resumed.
            "paused" in states || "idle" in states -> Playback.Paused
            else -> Playback.Stopped
        }.also { lastAudio[packageName] = it }
    }

    private fun requestGrant() {
        if (grantRequested) return
        grantRequested = true
        runCatching { shell("cmd notification allow_listener ${listener.flattenToString()}") }
            .onFailure { Log.w("AmbiSync", "Could not enable notification listener", it) }
    }

    /** Fallback until the listener is enabled. */
    private fun fromDumpsys(packageName: String): Playback {
        val out = runCatching { shell("dumpsys media_session") }.getOrDefault("")
        val states = Regex("""package=(\S+)\s[\s\S]*?state=PlaybackState \{state=(\d+)""")
            .findAll(out)
            .filter { it.groupValues[1] == packageName }
            .map { map(it.groupValues[2].toInt()) }
            .toList()
        if (states.isEmpty()) return if (packageName in seenWithSession) Playback.Stopped else Playback.Unknown
        seenWithSession += packageName
        return states.minBy { it.ordinal }
    }

    private fun map(state: Int?): Playback = when (state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> Playback.Playing
        PlaybackState.STATE_PAUSED -> Playback.Paused
        else -> Playback.Stopped
    }
}
