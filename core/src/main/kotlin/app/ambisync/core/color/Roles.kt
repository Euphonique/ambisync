package app.ambisync.core.color

/** What a channel of an entertainment area does. */
enum class ChannelRole {
    /** Lamps at the TV: own edge region of the picture, fast. */
    Ambilight,

    /** Lamps in the room (ceiling, far from the TV): whole-picture colour, dimmed and slow. */
    Room,

    /** Kept dark. */
    Off,
    ;

    companion object {
        /**
         * Suggestion from the Hue position: ceiling lamps (high z) and lamps far from the TV wall
         * (the TV is at y = +1 in Hue's coordinate system) are room lights, the rest ambilight.
         */
        fun suggest(position: ChannelPosition): ChannelRole =
            if (position.z > 0.5 || position.y < 0.3) Room else Ambilight
    }
}

/** How room lights behave (shared by all room channels). */
data class RoomLightSettings(
    /** Brightness relative to the ambilight lamps. */
    val brightness: Float = 0.4f,
    /** Smoothing time constant in milliseconds: room lights follow the picture slowly. */
    val smoothingMs: Float = 1_500f,
)
