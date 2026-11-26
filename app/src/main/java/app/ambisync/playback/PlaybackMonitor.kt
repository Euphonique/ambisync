package app.ambisync.playback

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import app.ambisync.core.orchestrator.Playback

/**
 * Playback state per app from active media sessions (no Plex webhooks / Plex Pass needed).
 * Apps that never had a session report [Playback.Unknown]; apps that had one and dropped it
 * (e.g. Plex back in its menu) report [Playback.Stopped].
 */
class PlaybackMonitor(private val context: Context, private val shell: (String) -> String) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, MediaListenerService::class.java)
    private val seenWithSession = HashSet<String>()
    private var grantRequested = false

    fun playbackOf(packageName: String): Playback {
        val states = try {
            sessions.getActiveSessions(listener).filter { it.packageName == packageName }.map { it.playbackState?.state }
        } catch (e: SecurityException) {
            requestGrant()
            return fromDumpsys(packageName)
        }
        if (states.isEmpty()) return if (packageName in seenWithSession) Playback.Stopped else Playback.Unknown
        seenWithSession += packageName
        return states.map { map(it) }.minBy { it.ordinal }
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
