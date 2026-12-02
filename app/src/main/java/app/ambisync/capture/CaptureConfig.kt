package app.ambisync.capture

/** Parameters passed to the capture helper. */
data class CaptureConfig(
    val width: Int = 160,
    /** 0 = derived from the display aspect ratio. */
    val height: Int = 0,
    /** Start rate; changed at runtime via [CaptureEngine.setRate]. */
    val fps: Int = CaptureEngine.RATE_NORMAL,
)
