package app.ambisync.core.orchestrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OrchestratorTest {
    private val plex = Source.App("com.plexapp.android")
    private val launcher = Source.App("com.spocky.projengmenu")
    private val hdmi = Source.Hdmi("com.sony.dtv.tvinput.external/.ExternalTvInputService/HW4")
    private val dimmed = LightAction.Scene("scene-1", "Kino Pause")

    private fun inputs(
        source: Source,
        enabled: Boolean = true,
        syncBox: Boolean = true,
        override: Override = Override.Auto,
        playback: Playback = Playback.Unknown,
        behavior: Behavior = Behavior(),
    ) = Inputs(source, enabled, syncBox, override, playback, behavior)

    @Test
    fun `policy picks the right driver`() {
        assertEquals(Target.Own(), Policy.decide(inputs(plex)))
        assertEquals(Target.SyncBox, Policy.decide(inputs(hdmi)))
        assertEquals(Target.Own(), Policy.decide(inputs(hdmi, syncBox = false)), "HDMI without Sync Box: own capture")
        assertEquals(Target.Idle(Situation.NotSynced, LightAction.Restore), Policy.decide(inputs(launcher, enabled = false)))
        assertEquals(Target.Idle(Situation.Standby, LightAction.Restore), Policy.decide(inputs(Source.Standby)))
        assertEquals(Target.Own(), Policy.decide(inputs(Source.TvTuner(null))))
    }

    @Test
    fun `override wins`() {
        assertEquals(Target.Idle(Situation.NotSynced, LightAction.Restore), Policy.decide(inputs(plex, override = Override.Off)))
        assertEquals(Target.Own(), Policy.decide(inputs(launcher, enabled = false, override = Override.AlwaysOn)))
        assertEquals(Target.SyncBox, Policy.decide(inputs(hdmi, override = Override.AlwaysOn)))
        assertEquals(
            Target.Idle(Situation.Standby, LightAction.Restore),
            Policy.decide(inputs(Source.Standby, override = Override.AlwaysOn)),
            "standby always idles",
        )
    }

    @Test
    fun `pause and stop follow the configured behaviour`() {
        val defaults = Behavior()
        assertEquals(Target.Own(frozen = true), Policy.decide(inputs(plex, playback = Playback.Paused, behavior = defaults)))
        assertEquals(Target.Own(), Policy.decide(inputs(plex, playback = Playback.Stopped, behavior = defaults)))

        val custom = Behavior(paused = dimmed, stopped = LightAction.Off)
        assertEquals(Target.Idle(Situation.Paused, dimmed), Policy.decide(inputs(plex, playback = Playback.Paused, behavior = custom)))
        assertEquals(
            Target.Idle(Situation.Stopped, LightAction.Off),
            Policy.decide(inputs(plex, playback = Playback.Stopped, behavior = custom)),
        )
        assertEquals(Target.Own(), Policy.decide(inputs(plex, playback = Playback.Paused, behavior = Behavior(paused = LightAction.Sync))))
    }

    @Test
    fun `playback does not matter for the Sync Box or disabled sources`() {
        assertEquals(Target.SyncBox, Policy.decide(inputs(hdmi, playback = Playback.Paused)))
        assertEquals(
            Target.Idle(Situation.NotSynced, LightAction.Restore),
            Policy.decide(inputs(launcher, enabled = false, playback = Playback.Paused)),
        )
    }

    @Test
    fun `sync is not a valid idle action and degrades to hold`() {
        val b = Behavior(standby = LightAction.Sync)
        assertEquals(Target.Idle(Situation.Standby, LightAction.Hold), Policy.decide(inputs(Source.Standby, behavior = b)))
    }

    @Test
    fun `first decision is immediate, later ones are debounced`() {
        val o = Orchestrator(debounceMs = 2_000)
        assertEquals(Target.Own(), o.update(inputs(plex), 0))
        assertNull(o.update(inputs(hdmi), 1_000))
        assertNull(o.update(inputs(hdmi), 2_500))
        assertEquals(Target.SyncBox, o.update(inputs(hdmi), 3_000))
        assertNull(o.update(inputs(hdmi), 4_000), "no repeated commits")
    }

    @Test
    fun `short detours do not switch`() {
        val o = Orchestrator(debounceMs = 2_000)
        o.update(inputs(plex), 0)
        assertNull(o.update(inputs(launcher, enabled = false), 1_000))
        assertNull(o.update(inputs(launcher, enabled = false), 2_500))
        assertNull(o.update(inputs(plex), 2_600))
        assertNull(o.update(inputs(launcher, enabled = false), 3_000), "debounce restarts")
        assertEquals(Target.Own(), o.target)
    }

    @Test
    fun `override change and standby act immediately`() {
        val o = Orchestrator(debounceMs = 2_000)
        o.update(inputs(plex), 0)
        assertEquals(Target.Idle(Situation.NotSynced, LightAction.Restore), o.update(inputs(plex, override = Override.Off), 100))
        assertEquals(Target.Own(), o.update(inputs(plex, override = Override.Auto), 200))
        assertEquals(Target.Idle(Situation.Standby, LightAction.Restore), o.update(inputs(Source.Standby), 300))
    }
}
