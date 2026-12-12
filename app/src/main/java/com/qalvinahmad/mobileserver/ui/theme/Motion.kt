package com.qalvinahmad.mobileserver.ui.theme

import androidx.compose.animation.core.CubicBezierEasing

/**
 * Motion tokens. Everything the user waits on stays under 300 ms, enters with ease-out, and
 * leaves faster than it arrived. Tab switches are not animated: they happen too often.
 * Compose honours the system animator scale, so "Remove animations" turns all of this off.
 */
object Motion {
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    const val PRESS = 140
    const val COLOR = 160
    const val MOVE = 200
    const val EXPAND = 220
    const val COLLAPSE = 160
    const val PUSH = 260
    const val POP = 200

    const val PRESSED_SCALE = 0.97f
}
