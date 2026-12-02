package app.ambisync.sync

import app.ambisync.tr
import android.content.Context
import android.util.Log
import app.ambisync.capture.CaptureEngine
import app.ambisync.core.color.ChannelColor
import app.ambisync.core.color.ColorEngine
import app.ambisync.core.color.ColorSettings
import app.ambisync.core.color.ColorSmoother
import app.ambisync.core.orchestrator.Inputs
import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Orchestrator
import app.ambisync.core.orchestrator.Override
import app.ambisync.core.orchestrator.Playback
import app.ambisync.core.orchestrator.Situation
import app.ambisync.core.orchestrator.Source
import app.ambisync.core.orchestrator.Target
import app.ambisync.data.BehaviorStore
import app.ambisync.data.ColorStore
import app.ambisync.core.color.ColorProfile
import app.ambisync.core.color.HdrDetection
import app.ambisync.core.color.HdrMode
import app.ambisync.hue.EntertainmentArea
import app.ambisync.hue.HueLights
import app.ambisync.hue.HueStore
import app.ambisync.hue.HueStreamer
import app.ambisync.hue.PairedBridge
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import app.ambisync.playback.PlaybackMonitor
import app.ambisync.source.SourceDetector
import app.ambisync.source.SourceRules
import app.ambisync.syncbox.SyncBoxStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread

sealed interface LightState {
    data object Off : LightState

    /** Service running, nothing decided yet (e.g. started while AmbiSync itself is in front). */
    data object Ready : LightState
    data object NotConfigured : LightState
    data class Idle(val situation: Situation, val action: LightAction) : LightState
    data object Starting : LightState
    data class Streaming(val areaName: String, val channels: Int, val frozen: Boolean) : LightState
    data class SyncBox(val name: String) : LightState
    /** Another app (e.g. Hue Sync on a PC, a music app) streams to the area: AmbiSync waits. */
    data class Foreign(val areaName: String) : LightState
    data class Error(val message: String) : LightState
}

/**
 * Decides who drives the entertainment area and performs the hand-over:
 * source + playback detection → [Orchestrator] → own capture, Sync Box, or a light action.
 * Never lets AmbiSync and the Sync Box stream at the same time.
 */
object SyncController {
    private const val TAG = "AmbiSync"
    private const val LOOP_MS = 500L
    private const val AREA_CHECK_MS = 10_000L
    private const val FOREIGN_CHECK_MS = 5_000L
    private const val STANDBY_LOOP_MS = 2_000L

    private val _state = MutableStateFlow<LightState>(LightState.Off)
    val state: StateFlow<LightState> = _state.asStateFlow()

    private val _source = MutableStateFlow<Source?>(null)
    val source: StateFlow<Source?> = _source.asStateFlow()

    private val _playback = MutableStateFlow(Playback.Unknown)
    val playback: StateFlow<Playback> = _playback.asStateFlow()

    private val _override = MutableStateFlow(Override.Auto)
    val override: StateFlow<Override> = _override.asStateFlow()

    /** Latest colours sent, for the UI (updated at most ~10×/s). */
    private val _colors = MutableStateFlow<List<ChannelColor>>(emptyList())
    val colors: StateFlow<List<ChannelColor>> = _colors.asStateFlow()

    @Volatile var settings = ColorSettings()

    private val _profile = MutableStateFlow(ColorProfile.Standard)
    /** Colour profile currently in use (selected automatically, see [ColorProfile.select]). */
    val profile: StateFlow<ColorProfile> = _profile.asStateFlow()

    private val _profileOverride = MutableStateFlow<ColorProfile?>(null)
    /** Manually chosen profile (quick menu); null = automatic selection. */
    val profileOverride: StateFlow<ColorProfile?> = _profileOverride.asStateFlow()

    /** Sets and persists the manual profile choice; takes effect on the next controller tick. */
    fun setProfileOverride(context: Context, profile: ColorProfile?) {
        context.getSharedPreferences("sync", Context.MODE_PRIVATE).edit()
            .putString("profile_override", profile?.name).apply()
        _profileOverride.value = profile
    }

    private val _hdr = MutableStateFlow(HdrMode.Sdr)
    val hdr: StateFlow<HdrMode> = _hdr.asStateFlow()

    private val _night = MutableStateFlow(false)
    /** Night mode currently dims the lights. */
    val night: StateFlow<Boolean> = _night.asStateFlow()
    @Volatile private var nightDim = 0.5f

    private val _calibrating = MutableStateFlow(false)
    /** While true the calibration screen is shown: sync is forced on with neutral colour settings. */
    val calibrating: StateFlow<Boolean> = _calibrating.asStateFlow()

    private val _protectedContent = MutableStateFlow(false)
    /** The app plays but the capture stays black for a while: probably DRM-protected video. */
    val protectedContent: StateFlow<Boolean> = _protectedContent.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)
    /**
     * A problem with the bridge (not reachable, certificate, no longer authorised), independent of
     * what the lights are doing; null = everything fine. Shown in the menu, status and quick menu.
     */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    /** User-facing description of a bridge failure. */
    internal fun describeBridgeError(e: Throwable, ip: String?): String {
        fun Throwable.chain() = generateSequence(this) { it.cause }
        val all = e.chain().toList()
        return when {
            all.any { it is java.security.cert.CertificateException } -> tr(
                "Die Hue Bridge weist sich mit einem unbekannten Zertifikat aus – bitte unter „Geräte“ neu koppeln.",
                "The Hue Bridge presents an unknown certificate – please pair it again under “Devices”.",
            )
            all.any { it is app.ambisync.net.HttpStatusException && it.code in setOf(401, 403) } -> tr(
                "AmbiSync ist bei der Hue Bridge nicht mehr angemeldet – bitte unter „Geräte“ neu koppeln.",
                "AmbiSync is no longer authorised at the Hue Bridge – please pair it again under “Devices”.",
            )
            all.any { it is java.net.SocketTimeoutException || it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> tr(
                "Hue Bridge nicht erreichbar${ip?.let { " ($it)" } ?: ""}. Ist sie eingeschaltet und im Netzwerk?",
                "Hue Bridge not reachable${ip?.let { " ($it)" } ?: ""}. Is it switched on and in the network?",
            )
            else -> tr("Problem mit der Hue Bridge: ", "Problem with the Hue Bridge: ") + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** Bumped when lamp roles or room light settings change, so a running session reloads them. */
    @Volatile var lampConfigVersion = 0
        private set

    fun onLampConfigChanged() {
        lampConfigVersion++
    }

    @Volatile private var highlight: Pair<Int, Long>? = null

    /** Lets one channel light up white for a moment, so the user sees which lamp is meant. */
    fun highlightChannel(channelId: Int) {
        highlight = channelId to (System.nanoTime() + 700_000_000L)
    }

    /** Applies [highlightChannel] to outgoing colours. */
    private val highlightTransform: (List<ChannelColor>) -> List<ChannelColor> = { colors ->
        val h = highlight
        if (h == null || System.nanoTime() > h.second) colors
        else colors.map { c -> if (c.channelId == h.first) ChannelColor(c.channelId, app.ambisync.core.color.Rgb(1f, 1f, 1f)) else c }
    }

    /**
     * Area whose settings page is open but which is not the area in use. While AmbiSync is in
     * front, its lamps get a short preview stream, so focusing a channel can light up exactly
     * that lamp (also single segments of a gradient strip).
     */
    @Volatile private var previewArea: EntertainmentArea? = null

    private val _previewing = MutableStateFlow<String?>(null)
    /** Id of the area currently streamed for the preview (null = none). */
    val previewing: StateFlow<String?> = _previewing.asStateFlow()

    fun setPreviewArea(area: EntertainmentArea?) {
        previewArea = area
        poke()
    }

    /** Last frame of the sync, so a session restarted after the preview can hold the same picture. */
    @Volatile private var lastHeld: app.ambisync.core.capture.Frame? = null

    /** White balance per channel of the active area; updated live by the calibration screen. */
    @Volatile var gains: Map<Int, app.ambisync.core.color.ChannelGains> = emptyMap()

    /** Settings before night mode / calibration are applied. */
    @Volatile private var baseSettings = ColorSettings()

    /** Incremented whenever [settings] change, so a held (frozen) picture can be recoloured live. */
    @Volatile var settingsVersion = 0
        private set

    private fun applyEffective() {
        val base = baseSettings
        settingsVersion++
        settings = when {
            _calibrating.value -> CALIBRATION_SETTINGS
            _night.value -> base.copy(brightness = base.brightness * nightDim)
            else -> base
        }
    }

    /** Called when the options shared by all profiles changed; applies them live. */
    fun onGeneralEdited(g: app.ambisync.data.ColorStore.General) {
        baseSettings = baseSettings.copy(colorMode = g.colorMode, sceneCuts = g.sceneCuts, ignoreStaticOverlays = g.ignoreStaticOverlays)
        applyEffective()
    }

    /** Called when a profile was edited; applies it live if it is the active one. */
    fun onProfileEdited(profile: ColorProfile, edited: ColorSettings) {
        if (profile == _profile.value) {
            baseSettings = edited
            applyEffective()
        }
    }

    /** Enters or leaves the calibration (starts the sync service if needed). */
    fun setCalibrating(context: Context, on: Boolean) {
        _calibrating.value = on
        applyEffective()
        if (on && runner == null) app.ambisync.service.SyncService.start(context)
    }

    /** Neutral settings so the calibration sees the lamps' real colour response. */
    private val CALIBRATION_SETTINGS = ColorSettings(
        saturation = 1f, gamma = 1f, brightness = 1f, minBrightness = 0f, smoothingMs = 80f,
        sceneCuts = false, ignoreStaticOverlays = false,
    )

    private var runner: Runner? = null

    @Synchronized
    fun start(context: Context) {
        if (runner != null) return
        _state.value = LightState.Ready
        _profileOverride.value = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
            .getString("profile_override", null)?.let { runCatching { ColorProfile.valueOf(it) }.getOrNull() }
        baseSettings = ColorStore(context).load(_profile.value)
        applyEffective()
        _override.value = runCatching {
            Override.valueOf(context.getSharedPreferences("sync", Context.MODE_PRIVATE).getString("override", null) ?: "Auto")
        }.getOrDefault(Override.Auto)
        runner = Runner(context.applicationContext).also { it.start() }
    }

    /** False if the controller loop has not completed a tick for a while (stuck or crashed). */
    fun isHealthy(): Boolean {
        val r = runner ?: return false
        return System.currentTimeMillis() - r.lastBeat < 60_000
    }

    @Synchronized
    fun stop() {
        runner?.stop()
        runner = null
        _state.value = LightState.Off
        _source.value = null
        _colors.value = emptyList()
    }

    /** Sets and persists the manual override (survives service restarts). */
    @Volatile private var workerThread: Thread? = null

    /**
     * Re-check the source right away instead of waiting for the next poll. Called by the key
     * service when another window comes to the front; checks again shortly after, because the
     * usage stats and TV input sessions can lag a few hundred milliseconds behind the window.
     */
    fun poke() {
        val t = workerThread ?: return
        java.util.concurrent.locks.LockSupport.unpark(t)
        pokeHandler.removeCallbacksAndMessages(null)
        pokeHandler.postDelayed({ workerThread?.let { java.util.concurrent.locks.LockSupport.unpark(it) } }, 250)
    }

    private val pokeHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun setOverride(context: Context, value: Override) {
        context.getSharedPreferences("sync", Context.MODE_PRIVATE).edit().putString("override", value.name).apply()
        _override.value = value
        // The user switched the sync explicitly: take the lamps over even from another app.
        if (value != Override.Off) takeOverRequested = true
        poke()
    }

    /** Set by an explicit user action: the next start may take the area over from another app. */
    @Volatile private var takeOverRequested = false

    private val _streamingAreaId = MutableStateFlow<String?>(null)
    /** Area AmbiSync streams to right now (sync or preview), for the area list. */
    val streamingAreaId: StateFlow<String?> = _streamingAreaId.asStateFlow()

    /** Another application streams to the area: AmbiSync does not take over by itself. */
    private class ForeignStreamerException(val area: EntertainmentArea) : Exception("area held by another app")

    private class Runner(private val context: Context) {
        @Volatile private var active = true
        @Volatile var lastBeat = System.currentTimeMillis()
        private lateinit var worker: Thread

        private val hueStore = HueStore(context)
        private val syncBoxStore = SyncBoxStore(context)
        private val behaviorStore = BehaviorStore(context)
        private val rules = SourceRules(context)
        private val orchestrator = Orchestrator()

        private var target: Target? = null
        private var own: OwnSession? = null
        private var ownRetryAt = 0L
        private var ownBackoffMs = 2_000L
        private var syncBoxDownUntil = 0L
        private var lastSyncBoxCheck = 0L
        private var lastHdrCheck = 0L
        /** Playback / source at the last HDR check: a change triggers a new check soon. */
        private var hdrCheckedFor: Pair<Source?, Playback>? = null
        private var hdrCheckDueAt = 0L
        private var lastAreaCheck = 0L
        private var lastBridgeCheck = 0L
        /** Another app streams to the area; checked every few seconds, no automatic take-over. */
        private var foreignBlocked = false
        private var lastForeignCheck = 0L
        private val syncPrefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
        /** AmbiSync's own streamer id at the bridge (learned after the first start). */
        private var ownStreamerId: String? = syncPrefs.getString("streamer_id", null)
        private val colorStore = ColorStore(context)
        private val nightStore = app.ambisync.data.NightStore(context)

        /** Last action applied while idle; decides whether the stored snapshot is still the "before" state. */
        private var lastIdleAction: LightAction? = null

        /** App for which the DRM notice was already shown (once per app until another app is used). */
        private var drmNoticeFor: String? = null

        private fun showDrmNotice(packageName: String) {
            if (drmNoticeFor == packageName || !app.ambisync.data.AppPrefs(context).drmNotice) return
            drmNoticeFor = packageName
            app.ambisync.quick.NoticeOverlay.show(
                context,
                tr("Video DRM geschützt. Ambilight nicht möglich.", "Video is DRM protected. Ambilight not possible."),
            )
        }

        /** AmbiSync's own UI is in front and the lights hold the last picture. */
        private var holdingForOwnApp = false

        /** The current target was decided while calibrating (the held picture would be a test colour). */
        private var targetFromCalibration = false

        private var preview: PreviewSession? = null
        /** Area the sync streamed to before the preview took over, to hand over cleanly afterwards. */
        private var beforePreview: EntertainmentArea? = null
        /** Preview that could not be started (not retried every tick). */
        private var previewFailedFor: String? = null

        fun start() {
            worker = thread(name = "ambisync-controller") { loop() }
            workerThread = worker
        }

        fun stop() {
            active = false
            worker.interrupt()
        }

        private fun publish(state: LightState) {
            if (active) _state.value = state
        }

        private fun loop() {
            val detector = SourceDetector(context)
            val playbackMonitor = PlaybackMonitor(context, detector::shell)
            // Keep Sony's background optimisation from killing the service (persists, needs shell).
            runCatching { detector.shell("dumpsys deviceidle whitelist +${context.packageName}") }
            try {
                while (active) {
                    try {
                        tick(detector, playbackMonitor)
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        // Never let one bad tick end the loop; the next tick starts fresh.
                        Log.e(TAG, "Controller tick failed", e)
                    }
                    lastBeat = System.currentTimeMillis()
                    // Nothing to do while the TV is off: poll less often.
                    // Sleep until the next poll, or until poke() wakes us (window change from the key service).
                    java.util.concurrent.locks.LockSupport.parkNanos(
                        (if (_source.value == Source.Standby) STANDBY_LOOP_MS else LOOP_MS) * 1_000_000L,
                    )
                    if (Thread.interrupted()) throw InterruptedException()
                }
            } catch (_: InterruptedException) {
            } finally {
                detector.close()
                val wasStreaming = target is Target.Own || own != null || preview != null
                Thread.interrupted()
                runCatching { endPreview(null) }
                stopOwn()
                // Service stopped ("Dienst beenden"): give the lights back as they were before the
                // sync. Not for the Sync Box: stopping AmbiSync must not end the HDMI ambilight.
                if (wasStreaming && target != Target.SyncBox) {
                    Thread.interrupted() // clear a pending interrupt so the restore can wait for the bridge
                    runCatching { performIdleAction(LightAction.Restore) }
                    hueStore.snapshot = null
                    Log.i(TAG, "Service stopped: lights restored")
                }
            }
        }

        private fun tick(detector: SourceDetector, playbackMonitor: PlaybackMonitor) {
            val now = System.currentTimeMillis()
            val source = try {
                detector.detect()
            } catch (e: Exception) {
                Log.w(TAG, "Source detection failed", e)
                _source.value ?: return
            }
            if (source != _source.value) Log.i(TAG, "Source: $source")
            _source.value = source

            val playback = if (source is Source.App) {
                runCatching { playbackMonitor.playbackOf(source.packageName) }.getOrDefault(Playback.Unknown)
            } else {
                Playback.Unknown
            }
            if (playback != _playback.value) Log.i(TAG, "Playback: $playback")
            _playback.value = playback

            // Fewer captures in apps (each capture of a video frame makes the video drop about one
            // frame). Already in the app's menus, so a video starting there does not stutter until
            // the playback is detected. Home screen, live TV and HDMI (games) keep the fast rate.
            val videoSaver = colorStore.loadGeneral().videoSaver
            val inVideoApp = (source is Source.App && source.packageName !in rules.homePackages) || playback == Playback.Playing
            app.ambisync.capture.CaptureEngine.setRate(
                if (videoSaver && inVideoApp) app.ambisync.capture.CaptureEngine.RATE_VIDEO
                else app.ambisync.capture.CaptureEngine.RATE_NORMAL,
            )

            val syncBox = syncBoxStore.load()
            // The Sync Box is used per HDMI port (setting "Sync Box"), not for all HDMI inputs.
            val portWantsBox = source is Source.Hdmi && rules.hdmiUsesSyncBox(source.inputId)
            val inputs = Inputs(
                source = source,
                sourceEnabled = rules.isEnabled(source),
                syncBoxUsable = syncBox != null && portWantsBox && now >= syncBoxDownUntil,
                override = if (_calibrating.value) Override.AlwaysOn else _override.value,
                playback = if (_calibrating.value) Playback.Unknown else playback,
                behavior = behaviorStore.load(),
            )
            // AmbiSync's own UI in front: don't switch anything, just hold what was running, so
            // opening the settings during a film does not make the lights jump. (Calibration is
            // excluded: it forces the sync on; after it the normal rules apply again.)
            val ownApp = source is Source.App && source.packageName == context.packageName && !_calibrating.value
            // Preview no longer wanted (page closed, area now in use, AmbiSync left): end it before
            // anything else touches the lights.
            if (preview != null && (!ownApp || previewArea?.id.let { it == null || it == hueStore.areaId })) endPreview(target)
            if (ownApp && !targetFromCalibration) {
                val t = target
                if (t is Target.Own && !holdingForOwnApp) {
                    holdingForOwnApp = true
                    own?.let { it.frozen = true; publishStreaming(it) }
                }
            } else {
                if (holdingForOwnApp) {
                    holdingForOwnApp = false
                    own?.let { it.frozen = (target as? Target.Own)?.frozen ?: false; publishStreaming(it) }
                }
                orchestrator.update(inputs, now)?.let { newTarget ->
                    Log.i(TAG, "Target $target -> $newTarget (source $source, playback $playback)")
                    val previous = target
                    target = newTarget
                    targetFromCalibration = _calibrating.value
                    ownBackoffMs = 2_000L
                    ownRetryAt = 0L
                    apply(previous, newTarget)
                }
            }

            updateProfile(detector, source, now)
            checkBridge(source, now)

            // Playing app, but the capture has been black for a while: DRM-protected video (secure layer).
            val session = own
            val protectedNow = session != null && target == Target.Own(false) && source is Source.App &&
                playback == Playback.Playing && session.blackForMs() > 8_000
            if (protectedNow && !_protectedContent.value && source is Source.App) showDrmNotice(source.packageName)
            if (source is Source.App && source.packageName != drmNoticeFor && !protectedNow) {
                // Another app (not just another episode): the notice may appear again later.
                if (source.packageName != context.packageName) drmNoticeFor = null
            }
            _protectedContent.value = protectedNow

            // Keep the chosen state healthy.
            val t = target
            // Settings page of another area open: preview stream on its lamps instead of the sync.
            val wanted = previewArea?.takeIf { ownApp && it.id != hueStore.areaId && t != Target.SyncBox }
            if (wanted == null) previewFailedFor = null
            if (wanted != null && wanted.id != previewFailedFor) {
                if (preview?.area?.id != wanted.id) startPreview(wanted)
                return
            }
            if (preview != null) endPreview(t)
            // Area changed (settings or quick menu) while syncing: hand the lights over cleanly.
            own?.let { session -> if (hueStore.areaId != session.area.id) switchArea(session.area.id, session.area.lightIds) }
            if (t is Target.Own) {
                // The bridge can end streaming by itself (e.g. the area is opened in the Hue app):
                // the DTLS connection stays up, but the lamps go back to normal. Restart then.
                val session = own
                if (session?.isRunning == true && now - lastAreaCheck > AREA_CHECK_MS) {
                    lastAreaCheck = now
                    val current = runCatching {
                        session.bridge.client().entertainmentAreas(session.bridge.appKey).firstOrNull { it.id == session.area.id }
                    }.getOrNull()
                    val ownId = ownStreamerId
                    if (current != null && current.status != "active") {
                        Log.w(TAG, "Bridge ended streaming of ${session.area.name} (status ${current.status}): restarting")
                        stopOwn()
                    } else if (current?.activeStreamer != null && ownId != null && current.activeStreamer != ownId) {
                        // Another app took the area over: leave it alone, only show it.
                        Log.w(TAG, "Another app streams to ${session.area.name}: waiting")
                        stopOwn(release = false)
                        foreignBlocked = true
                        lastForeignCheck = now
                        publish(LightState.Foreign(session.area.name))
                    }
                }
                if (foreignBlocked && (takeOverRequested || now - lastForeignCheck > FOREIGN_CHECK_MS)) {
                    lastForeignCheck = now
                    val bridge = hueStore.load()
                    val area = bridge?.let { loadArea(it) }
                    if (takeOverRequested || area == null || area.status != "active" || area.activeStreamer == ownStreamerId) {
                        Log.i(TAG, "Area free again (or take-over requested): resuming")
                        foreignBlocked = false
                    }
                }
                if (!foreignBlocked && own?.isRunning != true && now >= ownRetryAt) startOwnSafely(t.frozen || holdingForOwnApp)
                // A Sync Box may start syncing by itself when its HDMI input becomes active.
                if (syncBox != null && now - lastSyncBoxCheck > 5_000) {
                    lastSyncBoxCheck = now
                    runCatching { if (syncBox.client().execution().syncActive) syncBox.client().setSyncActive(false) }
                }
            }
        }

        /**
         * Picks the colour profile: HDR if the compositor shows an HDR video layer (checked shortly
         * after playback/source changes and every 30 s while AmbiSync drives the lights), otherwise
         * the profile assigned to the app.
         */
        private fun updateProfile(detector: SourceDetector, source: Source, now: Long) {
            // AmbiSync's own UI in front: keep the profile of the source the lights are holding,
            // unless the user picks a profile explicitly (then it must apply right away).
            if (source is Source.App && source.packageName == context.packageName && !_calibrating.value &&
                _profileOverride.value == null
            ) return
            if (target is Target.Own) {
                // `dumpsys SurfaceFlinger` stalls the compositor for ~50 ms on TV SoCs (a visible
                // hitch in videos). HDR does not change within a video: check ~1.5 s after playback
                // or source changes, then only every 30 s.
                val key = source to _playback.value
                if (key != hdrCheckedFor) {
                    hdrCheckedFor = key
                    hdrCheckDueAt = now + 1_500
                }
                if (now >= hdrCheckDueAt || now - lastHdrCheck > 30_000) {
                    hdrCheckDueAt = Long.MAX_VALUE
                    lastHdrCheck = now
                    val out = runCatching {
                        detector.shell("dumpsys SurfaceFlinger | grep -m1 -oE 'dataspace=BT2020(_ITU)?_(PQ|HLG)'")
                    }.getOrDefault("")
                    val hdr = HdrDetection.parse(out)
                    if (hdr != _hdr.value) Log.i(TAG, "HDR: $hdr")
                    _hdr.value = hdr
                }
            } else {
                _hdr.value = HdrMode.Sdr
            }
            val assigned = when (source) {
                is Source.App -> colorStore.appProfile(source.packageName)
                is Source.TvTuner -> colorStore.tunerProfile
                // HDMI: fixed profile per port, or automatic (detected console -> Game).
                is Source.Hdmi -> rules.hdmiProfile(source.inputId)
                    ?: if (source.isGame) ColorProfile.Game else ColorProfile.Standard
                else -> ColorProfile.Standard
            }
            val game = false // consoles are already part of the assigned profile
            val profile = _profileOverride.value ?: ColorProfile.select(_hdr.value, assigned, game)
            val nightNow = nightStore.isActiveNow()
            nightDim = nightStore.dim
            if (profile != _profile.value || nightNow != _night.value) {
                if (profile != _profile.value) Log.i(TAG, "Profile: $profile")
                if (nightNow != _night.value) Log.i(TAG, "Night mode: $nightNow")
                _profile.value = profile
                _night.value = nightNow
                baseSettings = colorStore.load(profile)
                applyEffective()
            }
        }

        private fun apply(previous: Target?, newTarget: Target) {
            foreignBlocked = false
            if (newTarget !is Target.Idle && (previous == null || previous is Target.Idle)) takeSnapshot()
            when (newTarget) {
                is Target.Own -> {
                    val running = own
                    if (running?.isRunning == true) {
                        running.frozen = newTarget.frozen
                        publishStreaming(running)
                    } else {
                        startOwnSafely(newTarget.frozen)
                    }
                }
                Target.SyncBox -> {
                    stopOwn()
                    val syncBox = syncBoxStore.load()
                    try {
                        try {
                            syncBox!!.client().setSyncActive(true)
                        } catch (e: Exception) {
                            // New IP from the router? Find the box again by its id and retry once.
                            if (!app.ambisync.net.DeviceLocator.relocateSyncBox(context)) throw e
                            syncBoxStore.load()!!.client().setSyncActive(true)
                        }
                        publish(LightState.SyncBox(syncBox!!.name))
                    } catch (e: Exception) {
                        Log.w(TAG, "Sync Box not reachable, falling back to own capture", e)
                        syncBoxDownUntil = System.currentTimeMillis() + 60_000
                        publish(LightState.Error(tr("Sync Box nicht erreichbar – nutze eigene Aufnahme", "Sync Box not reachable – using own capture")))
                    }
                }
                is Target.Idle -> {
                    stopOwn()
                    syncBoxStore.load()?.let { box -> runCatching { box.client().setSyncActive(false) } }
                    // Right after start nothing was synced yet: never touch the lights (a stored snapshot may be stale).
                    if (previous != null) performIdleAction(newTarget.action)
                    lastIdleAction = newTarget.action
                    publish(LightState.Idle(newTarget.situation, newTarget.action))
                }
            }
        }

        /**
         * Remembers the light state before syncing. After "off" or a scene the lights show *our*
         * state, so the earlier snapshot is kept; otherwise the current state is the "before" state.
         */
        private fun takeSnapshot() {
            val keep = (lastIdleAction == LightAction.Off || lastIdleAction is LightAction.Scene) && hueStore.snapshot != null
            if (keep) return
            val bridge = hueStore.load() ?: return
            val area = loadArea(bridge) ?: return
            runCatching { hueStore.snapshot = HueLights(bridge).snapshot(area.lightIds) }
                .onSuccess { Log.i(TAG, "Snapshot of ${area.lightIds.size} light(s) taken") }
                .onFailure { Log.w(TAG, "Snapshot failed", it) }
        }

        /**
         * The user switched the area while AmbiSync was streaming. The snapshot is kept per light and
         * always means "state before AmbiSync first touched this light":
         * - lights only in the old area get that state back now,
         * - lights in both areas keep their original entry (never re-read: right after streaming
         *   the bridge reports a transient state, e.g. "on, warm white" for a light that was off),
         * - lights new to the session are read once, then streaming starts on the new area.
         */
        private fun switchArea(oldAreaId: String, oldLightIds: List<String>) {
            stopOwn()
            val bridge = hueStore.load() ?: return
            val newArea = loadArea(bridge) ?: return
            val snapshot = hueStore.snapshot ?: org.json.JSONObject()
            val newIds = newArea.lightIds.toSet()

            val leaving = org.json.JSONObject()
            oldLightIds.filter { it !in newIds && snapshot.has(it) }.forEach { id ->
                leaving.put(id, snapshot.getJSONObject(id))
                snapshot.remove(id)
            }
            if (leaving.length() > 0) {
                waitUntilReleased(bridge, oldAreaId)
                runCatching { HueLights(bridge).restore(leaving) }
                    .onFailure { Log.w(TAG, "Restoring lights of the previous area failed", it) }
            }

            val unknown = newArea.lightIds.filter { !snapshot.has(it) && it !in oldLightIds }
            if (unknown.isNotEmpty()) {
                runCatching {
                    val fresh = HueLights(bridge).snapshot(unknown)
                    fresh.keys().forEach { id -> snapshot.put(id, fresh.getJSONObject(id)) }
                }.onFailure { Log.w(TAG, "Snapshot of the new area failed", it) }
            }
            hueStore.snapshot = snapshot
            lastIdleAction = null
            Log.i(TAG, "Area switched to ${newArea.name}: restored ${leaving.length()}, kept ${snapshot.length() - unknown.size}, new ${unknown.size}")
        }

        /**
         * Waits until the bridge reports the area as no longer streaming (max. ~3 s). Commands sent
         * earlier can be overwritten by the bridge while it hands the lights back.
         */
        private fun waitUntilReleased(bridge: PairedBridge, areaId: String?) {
            Thread.sleep(300)
            if (areaId == null) return
            repeat(9) {
                val area = runCatching { bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId } }.getOrNull()
                if (area == null || area.status != "active") return
                Thread.sleep(300)
            }
        }

        private fun performIdleAction(action: LightAction) {
            val bridge = hueStore.load() ?: return
            // Give the bridge time to release the lights after streaming stopped.
            waitUntilReleased(bridge, hueStore.areaId)
            runCatching {
                val lights = HueLights(bridge)
                when (action) {
                    LightAction.Restore -> hueStore.snapshot?.let { lights.restore(it) }
                    LightAction.Off -> loadArea(bridge)?.let { lights.switchOff(it.lightIds) }
                    is LightAction.Scene -> lights.recallScene(action.id)
                    LightAction.Hold, LightAction.Sync -> Unit
                }
            }.onFailure { Log.w(TAG, "Light action $action failed", it) }
        }

        private fun loadArea(bridge: PairedBridge): EntertainmentArea? {
            val areaId = hueStore.areaId ?: return null
            return runCatching { bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId } }.getOrNull()
        }

        private fun startOwnSafely(frozen: Boolean) {
            if (own?.isRunning == true) return
            stopOwn()
            val bridge = hueStore.load()
            val areaId = hueStore.areaId
            if (bridge == null || areaId == null) {
                publish(LightState.NotConfigured)
                ownRetryAt = System.currentTimeMillis() + 10_000
                return
            }
            publish(LightState.Starting)
            try {
                // Hand-over: the Sync Box must release the area first.
                syncBoxStore.load()?.let { box -> runCatching { box.client().setSyncActive(false) } }
                val area = waitUntilAreaFree(bridge, areaId)
                val session = OwnSession(context, bridge, area).also {
                    it.frozen = frozen
                    it.start()
                }
                own = session
                _problem.value = null
                _streamingAreaId.value = area.id
                takeOverRequested = false
                learnStreamerId(bridge, area.id)
                Log.i(TAG, "Streaming to ${area.name} (${area.lightIds.size} light(s), ${area.channels.size} channels)")
                ownBackoffMs = 2_000L
                publishStreaming(session)
            } catch (e: ForeignStreamerException) {
                Log.w(TAG, "Another app streams to ${e.area.name}: not taking over")
                foreignBlocked = true
                lastForeignCheck = System.currentTimeMillis()
                publish(LightState.Foreign(e.area.name))
            } catch (e: Exception) {
                Log.w(TAG, "Own streaming failed", e)
                stopOwn()
                _problem.value = describeBridgeError(e, bridge.ip)
                publish(LightState.Error(_problem.value!!))
                ownRetryAt = System.currentTimeMillis() + ownBackoffMs
                ownBackoffMs = (ownBackoffMs * 2).coerceAtMost(30_000L)
                // The bridge may have got a new IP from the router: find it again by its id.
                if (app.ambisync.net.DeviceLocator.relocateBridge(context)) ownRetryAt = 0L
            }
        }

        private fun publishStreaming(session: OwnSession) =
            publish(LightState.Streaming(session.area.name, session.area.channels.size, session.frozen))

        /**
         * Waits (max. ~6 s) until no other streamer (e.g. the Sync Box handing over) holds the area.
         * Still held by another app afterwards: [ForeignStreamerException], unless the user asked
         * to take over. A stale stream of AmbiSync itself is taken over right away.
         */
        private fun waitUntilAreaFree(bridge: PairedBridge, areaId: String): EntertainmentArea {
            val client = bridge.client()
            repeat(12) {
                val area = client.entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId }
                    ?: throw IllegalStateException(tr("Entertainment-Bereich nicht mehr vorhanden", "Entertainment area no longer exists"))
                if (area.status != "active") return area
                if (ownStreamerId != null && area.activeStreamer == ownStreamerId) return area
                if (it == 11) {
                    if (takeOverRequested) return area
                    throw ForeignStreamerException(area)
                }
                Thread.sleep(500)
            }
            error("unreachable")
        }

        /** Remembers which streamer id the bridge shows for AmbiSync (stable per app key). */
        private fun learnStreamerId(bridge: PairedBridge, areaId: String) {
            val id = runCatching { bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId }?.activeStreamer }.getOrNull()
            if (id != null && id != ownStreamerId) {
                ownStreamerId = id
                syncPrefs.edit().putString("streamer_id", id).apply()
            }
        }

        /**
         * Every 30 s (and only while the TV is on): is the bridge reachable and does it accept
         * AmbiSync? Sets or clears [problem], so errors show even while nothing is synced.
         */
        private fun checkBridge(source: Source, now: Long) {
            if (source == Source.Standby || now - lastBridgeCheck < 30_000) return
            lastBridgeCheck = now
            val bridge = hueStore.load()
            if (bridge == null) {
                _problem.value = null
                return
            }
            runCatching { bridge.client().entertainmentAreas(bridge.appKey) }
                .onSuccess { areas ->
                    val areaId = hueStore.areaId
                    _problem.value = if (areaId != null && areas.none { it.id == areaId }) tr(
                        "Der gewählte Entertainment-Bereich existiert nicht mehr – bitte unter „Bereich“ neu wählen.",
                        "The chosen entertainment area no longer exists – please choose one under “Area”.",
                    ) else null
                }
                .onFailure { e ->
                    if (app.ambisync.net.DeviceLocator.relocateBridge(context)) lastBridgeCheck = 0L
                    else _problem.value = describeBridgeError(e, bridge.ip)
                }
        }

        private fun startPreview(area: EntertainmentArea) {
            preview?.let { finishPreview(it, emptySet()) }
            preview = null
            _previewing.value = null
            val bridge = hueStore.load() ?: return
            own?.let { session ->
                beforePreview = session.area
                stopOwn()
                waitUntilReleased(bridge, session.area.id)
            }
            val fresh = runCatching { bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == area.id } }.getOrNull()
            if (fresh != null && fresh.status == "active" && fresh.activeStreamer != ownStreamerId) {
                // Another app (e.g. a music app) streams there: no preview, the page falls back to "identify".
                Log.i(TAG, "Preview of ${area.name} skipped: another app streams there")
                previewFailedFor = area.id
                return
            }
            val snapshot = runCatching { HueLights(bridge).snapshot(area.lightIds) }.getOrNull()
            try {
                val session = PreviewSession(context, bridge, area, snapshot)
                session.start()
                preview = session
                _previewing.value = area.id
                _streamingAreaId.value = area.id
                Log.i(TAG, "Preview of ${area.name} started")
            } catch (e: Exception) {
                Log.w(TAG, "Preview of ${area.name} failed", e)
                previewFailedFor = area.id
                snapshot?.let { runCatching { HueLights(bridge).restore(it) } }
            }
        }

        /** Ends the preview; [t] = current target (null: service stops). */
        private fun endPreview(t: Target?) {
            val session = preview ?: return
            preview = null
            _previewing.value = null
            _streamingAreaId.value = own?.area?.id
            val loaded = loadArea(session.bridge)
            // Load before stopping: the area list is needed right after, and every ms counts.
            val before = beforePreview
            beforePreview = null
            val switching = before != null && hueStore.areaId != before.id
            session.stop()
            // Same area as before: resume the sync at once, so shared lamps (e.g. a strip in both
            // areas) hardly fall back to their normal state in between. The other lamps of the
            // preview area are restored afterwards.
            if (t is Target.Own && !switching) startOwnSafely(t.frozen || holdingForOwnApp)
            val resumed = if (t is Target.Own) loaded?.lightIds?.toSet() ?: emptySet() else emptySet()
            restoreAfterPreview(session, resumed)
            if (switching) switchArea(before!!.id, before.lightIds)
            Log.i(TAG, "Preview of ${session.area.name} ended")
        }

        private fun finishPreview(session: PreviewSession, keep: Set<String>) {
            session.stop()
            restoreAfterPreview(session, keep)
        }

        private fun restoreAfterPreview(session: PreviewSession, keep: Set<String>) {
            val snapshot = session.snapshot ?: return
            val restore = org.json.JSONObject()
            snapshot.keys().forEach { id -> if (id !in keep) restore.put(id, snapshot.getJSONObject(id)) }
            if (restore.length() == 0) return
            waitUntilReleased(session.bridge, session.area.id)
            runCatching { HueLights(session.bridge).restore(restore) }
                .onFailure { Log.w(TAG, "Restoring lights after the preview failed", it) }
        }

        /** [release] = false: the area now belongs to another app, do not end its stream. */
        private fun stopOwn(release: Boolean = true) {
            own?.stop(release)
            own = null
            _streamingAreaId.value = _previewing.value
            _colors.value = emptyList()
        }
    }

    /** Dim light on all lamps of an area, so [highlightChannel] can show one of them. */
    private class PreviewSession(
        private val context: Context,
        val bridge: PairedBridge,
        val area: EntertainmentArea,
        /** State of the lamps before the preview. */
        val snapshot: org.json.JSONObject?,
    ) {
        private var streamer: HueStreamer? = null

        fun start() {
            val roles = app.ambisync.data.LampRoleStore(context).roles(area.id, area.channels)
            val dim = app.ambisync.core.color.Rgb(0.10f, 0.08f, 0.05f)
            val black = app.ambisync.core.color.Rgb(0f, 0f, 0f)
            val smoother = ColorSmoother(150f)
            smoother.setTargets(area.channels.map { ch ->
                ChannelColor(ch.id, if (roles[ch.id] == app.ambisync.core.color.ChannelRole.Off) black else dim)
            })
            smoother.snap()
            streamer = HueStreamer(bridge, area.id, smoother, transform = highlightTransform).also { it.start() }
        }

        fun stop() {
            streamer?.stop()
            streamer = null
        }
    }

    /** Capture + colour engine + Hue streaming for one area. */
    private class OwnSession(private val context: Context, val bridge: PairedBridge, val area: EntertainmentArea) {
        private var streamer: HueStreamer? = null
        private var listener: CaptureEngine.FrameListener? = null
        private var lastUiUpdate = 0L

        /** While frozen the last colours keep being sent, new frames are ignored. */
        @Volatile var frozen = false

        /** Since when the last frames were completely black (0 = not black). */
        @Volatile private var blackSince = 0L

        /** Copy of the last processed frame, re-evaluated while frozen when the settings change. */
        private var held: app.ambisync.core.capture.Frame? = null
        private var heldVersion = -1
        private var heldLampVersion = -1

        fun blackForMs(): Long = blackSince.let { if (it == 0L) 0L else System.currentTimeMillis() - it }

        private fun trackBlack(frame: app.ambisync.core.capture.Frame) {
            val p = frame.pixels
            var black = true
            var i = 0
            while (i < p.size) {
                if ((p[i].toInt() and 0xFF) > 12 || (p[i + 1].toInt() and 0xFF) > 12 || (p[i + 2].toInt() and 0xFF) > 12) {
                    black = false
                    break
                }
                i += 16 // every 4th pixel is enough
            }
            blackSince = if (!black) 0L else if (blackSince == 0L) System.currentTimeMillis() else blackSince
        }

        val isRunning: Boolean get() = streamer?.isRunning == true

        fun start() {
            val engine = ColorEngine(area.channels, settings)
            val smoother = ColorSmoother(settings.smoothingMs)
            gains = app.ambisync.data.CalibrationStore(context).load(area.id)
            val lampStore = app.ambisync.data.LampRoleStore(context)
            var lampVersion = -1
            fun applyLampConfig() {
                if (lampVersion == lampConfigVersion) return
                lampVersion = lampConfigVersion
                val roles = lampStore.roles(area.id, area.channels)
                val room = lampStore.room(area.id)
                engine.roles = roles
                engine.room = room
                smoother.perChannelMs = roles.filterValues { it == app.ambisync.core.color.ChannelRole.Room }.mapValues { room.smoothingMs }
            }
            applyLampConfig()
            // Restarted while holding (e.g. after the preview or a bridge restart): show the last
            // picture right away. Without colours nothing would be sent, and the bridge ends the
            // stream after ~10 s without packets (lamps fall back to their normal state).
            // Nothing held yet (e.g. service started with AmbiSync in front): just sync live.
            if (frozen && lastHeld == null) frozen = false
            if (frozen) lastHeld?.let { frame ->
                held = frame
                engine.settings = settings
                smoother.setTargets(engine.process(frame))
                smoother.snap()
                heldVersion = settingsVersion
                heldLampVersion = lampConfigVersion
            }
            val s = HueStreamer(bridge, area.id, smoother, gains = { gains }, transform = highlightTransform) { colors ->
                if (lampVersion != lampConfigVersion) synchronized(engine) { applyLampConfig() }
                // While holding a picture, apply changed settings (quick menu, colour page) to it live.
                if (frozen && (heldVersion != settingsVersion || heldLampVersion != lampConfigVersion)) {
                    synchronized(engine) {
                        held?.let { frame ->
                            engine.settings = settings
                            smoother.timeConstantMs = settings.smoothingMs
                            smoother.setTargets(engine.process(frame))
                        }
                        heldVersion = settingsVersion
                        heldLampVersion = lampConfigVersion
                    }
                }
                val now = System.nanoTime()
                if (now - lastUiUpdate > 100_000_000L) {
                    lastUiUpdate = now
                    _colors.value = colors
                }
            }
            s.start()
            streamer = s
            val l = CaptureEngine.FrameListener { frame ->
                trackBlack(frame)
                if (frozen) return@FrameListener
                synchronized(engine) {
                    engine.settings = settings
                    smoother.timeConstantMs = settings.smoothingMs
                    smoother.setTargets(engine.process(frame))
                    // Hard scene cut: jump instead of fading through unrelated colours.
                    if (engine.lastFrameWasCut) smoother.snap()
                    // Keep a copy (buffer reused) for recolouring while frozen.
                    val copy = held?.takeIf { it.pixels.size == frame.pixels.size }?.pixels ?: ByteArray(frame.pixels.size)
                    System.arraycopy(frame.pixels, 0, copy, 0, copy.size)
                    held = app.ambisync.core.capture.Frame(frame.width, frame.height, frame.timestampNanos, copy)
                    lastHeld = held
                    heldVersion = settingsVersion
                }
            }
            listener = l
            CaptureEngine.addListener(l)
            CaptureEngine.start(context)
        }

        fun stop(release: Boolean = true) {
            listener?.let { CaptureEngine.removeListener(it) }
            CaptureEngine.stop()
            streamer?.stop(release)
            streamer = null
        }
    }
}
