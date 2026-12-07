package com.vpr.screenlate.core.media

import kotlin.math.abs

/** Supported sentence-audio playback and export speed multipliers. */
object PlaybackSpeeds {
    const val DEFAULT: Float = 1.0f
    const val MIN: Float = 0.5f
    const val MAX: Float = 2.5f
    val SUPPORTED: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f)
    private const val TOLERANCE = 0.001f

    fun isIdentity(speed: Float): Boolean = speed.isFinite() && abs(speed - DEFAULT) < TOLERANCE

    fun resolve(speed: Float): Float? {
        if (!speed.isFinite()) return null
        return SUPPORTED.firstOrNull { abs(it - speed) <= TOLERANCE }
    }
}
