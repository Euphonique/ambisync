package app.ambisync.ui

import androidx.compose.runtime.compositionLocalOf

/**
 * Whether a screen may grab the initial focus. False when the screen is shown as content next to
 * the main menu rail: focus stays in the rail until the user moves right.
 */
val LocalAutoFocus = compositionLocalOf { true }
