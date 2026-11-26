package app.ambisync.core.color

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LetterboxDetectorTest {

    private val letterboxed = frame(160, 90) { _, y -> if (y < 12 || y >= 78) BLACK else GREY }

    @Test
    fun `detects letterbox bars`() {
        assertEquals(Insets(0, 12, 0, 12), LetterboxDetector().detect(letterboxed))
    }

    @Test
    fun `detects pillarbox bars`() {
        val f = frame(160, 90) { x, _ -> if (x < 20 || x >= 140) BLACK else GREY }
        assertEquals(Insets(20, 0, 20, 0), LetterboxDetector().detect(f))
    }

    @Test
    fun `ignores a few bright pixels in a bar (subtitles, logos)`() {
        val f = frame(160, 90) { x, y -> if ((y < 12 || y >= 78) && !(y == 5 && x == 80)) BLACK else GREY }
        assertEquals(Insets(0, 12, 0, 12), LetterboxDetector().detect(f))
    }

    @Test
    fun `fully black frame says nothing`() {
        assertNull(LetterboxDetector().detect(frame(160, 90) { _, _ -> BLACK }))
    }

    @Test
    fun `dark scene with huge black area is not treated as bars`() {
        val f = frame(160, 90) { _, y -> if (y < 60) BLACK else GREY }
        assertEquals(0, LetterboxDetector().detect(f)!!.top)
    }

    @Test
    fun `bars are only accepted after being stable`() {
        val d = LetterboxDetector(stableFrames = 3)
        d.update(letterboxed)
        d.update(letterboxed)
        assertEquals(Insets.NONE, d.current)
        d.update(letterboxed)
        assertEquals(Insets(0, 12, 0, 12), d.current)

        // A black frame (fade) keeps the bars.
        d.update(frame(160, 90) { _, _ -> BLACK })
        assertEquals(Insets(0, 12, 0, 12), d.current)
    }
}
