package app.ambisync.core.orchestrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OrchestratorTest {
    private val plex = Source.App("com.plexapp.android")
    private val launcher = Source.App("com.spocky.projengmenu")
    private val hdmi = Source.Hdmi("com.sony.dtv.tvinput.external/.ExternalTvInputService/HW4")

    private fun inputs(source: Source, enabled: Boolean = true, syncBox: Boolean = true, override: Override = Override.Auto) =
        Inputs(source, enabled, syncBox, override)

    @Test
    fun `policy picks the right driver`() {
        assertEquals(Target.Own, Policy.decide(inputs(plex)))
        assertEquals(Target.SyncBox, Policy.decide(inputs(hdmi)))
        assertEquals(Target.Own, Policy.decide(inputs(hdmi, syncBox = false)), "HDMI without Sync Box: own capture")
        assertEquals(Target.Idle, Policy.decide(inputs(launcher, enabled = false)))
        assertEquals(Target.Idle, Policy.decide(inputs(Source.Standby)))
        assertEquals(Target.Own, Policy.decide(inputs(Source.TvTuner(null))))
    }

    @Test
    fun `override wins`() {
        assertEquals(Target.Idle, Policy.decide(inputs(plex, override = Override.Off)))
        assertEquals(Target.Own, Policy.decide(inputs(launcher, enabled = false, override = Override.AlwaysOn)))
        assertEquals(Target.SyncBox, Policy.decide(inputs(hdmi, override = Override.AlwaysOn)))
        assertEquals(Target.Idle, Policy.decide(inputs(Source.Standby, override = Override.AlwaysOn)), "standby always idles")
    }

    @Test
    fun `first decision is immediate, later ones are debounced`() {
        val o = Orchestrator(debounceMs = 2_000)
        assertEquals(Target.Own, o.update(inputs(plex), 0))
        assertNull(o.update(inputs(hdmi), 1_000))
        assertNull(o.update(inputs(hdmi), 2_500))
        assertEquals(Target.SyncBox, o.update(inputs(hdmi), 3_000))
        assertNull(o.update(inputs(hdmi), 4_000), "no repeated commits")
    }

    @Test
    fun `short detours do not switch`() {
        val o = Orchestrator(debounceMs = 2_000)
        o.update(inputs(plex), 0)
        // Plex -> launcher for 1.5 s -> Plex again
        assertNull(o.update(inputs(launcher, enabled = false), 1_000))
        assertNull(o.update(inputs(launcher, enabled = false), 2_500))
        assertNull(o.update(inputs(plex), 2_600))
        assertNull(o.update(inputs(launcher, enabled = false), 3_000), "debounce restarts")
        assertEquals(Target.Own, o.target)
    }

    @Test
    fun `override change and standby act immediately`() {
        val o = Orchestrator(debounceMs = 2_000)
        o.update(inputs(plex), 0)
        assertEquals(Target.Idle, o.update(inputs(plex, override = Override.Off), 100))
        assertEquals(Target.Own, o.update(inputs(plex, override = Override.Auto), 200))
        assertEquals(Target.Idle, o.update(inputs(Source.Standby), 300))
    }
}
