package com.vpr.screenlate.core.media

import kotlin.math.sqrt

/**
 * Deterministic per-cut splice plan describing overlap-add crossfade and phase-alignment shifts
 * shared by both `Result` preview and Anki Opus export.
 */
internal class AudioSplicePlan private constructor(
    val edit: AudioEdit,
    val seams: List<Seam>,
) {
    /**
     * One internal splice between `edit.kept[index]` and `edit.kept[index + 1]`.
     *
     * The last [fadeFrames] frames of `kept[index]` are raised-cosine crossfaded with
     * `[shiftFrames, shiftFrames + fadeFrames)` of `kept[index + 1]`, reducing total output
     * by `fadeFrames + shiftFrames` frames.
     */
    data class Seam(val fadeFrames: Int, val shiftFrames: Int) {
        init {
            require(fadeFrames >= 0 && shiftFrames >= 0)
            require(fadeFrames > 0 || shiftFrames == 0)
        }

        val removedFrames: Long get() = fadeFrames.toLong() + shiftFrames.toLong()
    }

    init {
        val expectedSeams = maxOf(0, edit.kept.size - 1)
        require(seams.size == expectedSeams) {
            "Expected $expectedSeams seams for ${edit.kept.size} kept ranges, got ${seams.size}"
        }
        for (i in edit.kept.indices) {
            val leftUsed = if (i > 0) seams[i - 1].removedFrames else 0L
            val rightUsed = if (i < edit.kept.lastIndex) seams[i].fadeFrames.toLong() else 0L
            require(leftUsed + rightUsed <= edit.kept[i].frames) {
                "Seam budgets ($leftUsed + $rightUsed) exceed kept range $i length (${edit.kept[i].frames})"
            }
        }
    }

    val outputFrames: Long = edit.outputFrames - seams.sumOf { it.removedFrames }

    /** Maps a spliced output frame offset back to a monotonic source frame in [edit.selection]. */
    fun sourceFrame(splicedOffset: Long): Long {
        require(splicedOffset in 0L..outputFrames)
        if (edit.kept.isEmpty()) return edit.selection.endExclusive
        var remaining = splicedOffset
        for (i in edit.kept.indices) {
            val range = edit.kept[i]
            val leftUsed = if (i > 0) seams[i - 1].removedFrames else 0L
            val rightFade = if (i < edit.kept.lastIndex) seams[i].fadeFrames.toLong() else 0L
            val bodyStart = range.start + leftUsed
            val bodyFrames = range.frames - leftUsed - rightFade
            if (remaining < bodyFrames) return bodyStart + remaining
            remaining -= bodyFrames
            if (i < edit.kept.lastIndex && rightFade > 0L) {
                if (remaining < rightFade) return (range.endExclusive - rightFade) + remaining
                remaining -= rightFade
            }
        }
        return edit.selection.endExclusive
    }

    /**
     * Slices this resolved plan onto a sub-[window] inside [edit.selection], preserving exact
     * pre-resolved phase shifts for every seam strictly inside [window] and preserving or
     * re-resolving phase alignment when a boundary falls inside a seam's neighborhood.
     */
    fun slice(
        window: AudioRange,
        sampleRate: Int,
        readSlice: ((AudioRange) -> ByteArray?)? = null,
        checkActive: () -> Unit = {},
    ): AudioSplicePlan {
        if (window == edit.selection) return this
        val subEdit = AudioEdit(window, edit.exclusions)
        if (subEdit.kept.size <= 1) return none(subEdit)
        val minSeam = minSeamFrames(sampleRate)
        val targetMaxShift = if (sampleRate > 0) maxOf(0L, sampleRate * TARGET_PHASE_SEARCH_MILLIS / 1000L) else 0L
        val originalByBoundary = HashMap<Pair<Long, Long>, Seam>(seams.size)
        for (i in seams.indices) {
            originalByBoundary[edit.kept[i].endExclusive to edit.kept[i + 1].start] = seams[i]
        }
        val subSeams = List(subEdit.kept.size - 1) { index ->
            checkActive()
            val left = subEdit.kept[index]
            val right = subEdit.kept[index + 1]
            val orig = originalByBoundary[left.endExclusive to right.start] ?: Seam(0, 0)
            if (orig.fadeFrames == 0) {
                Seam(0, 0)
            } else {
                val availA = left.frames / 2L
                val availB = right.frames / 2L
                if (orig.fadeFrames.toLong() <= availA && orig.removedFrames <= availB) {
                    orig
                } else {
                    val fade = minOf(orig.fadeFrames.toLong(), availA, availB)
                    if (fade < minSeam) {
                        Seam(0, 0)
                    } else {
                        val leftTrimDelta = orig.fadeFrames.toLong() - fade
                        val preservedShift = orig.shiftFrames.toLong() + leftTrimDelta
                        if (preservedShift + fade <= availB) {
                            Seam(fade.toInt(), preservedShift.toInt())
                        } else {
                            val fadeInt = fade.toInt()
                            val maxShift = minOf(targetMaxShift, availB - fade).toInt()
                            val shift = if (maxShift > 0 && readSlice != null) {
                                findBestPhaseShift(
                                    tailRange = AudioRange(left.endExclusive - fade, left.endExclusive),
                                    headRange = AudioRange(right.start, right.start + fade + maxShift),
                                    fadeFrames = fadeInt,
                                    maxShift = maxShift,
                                    readSlice = readSlice,
                                    checkActive = checkActive,
                                )
                            } else {
                                0
                            }
                            Seam(fadeInt, shift)
                        }
                    }
                }
            }
        }
        return AudioSplicePlan(subEdit, subSeams)
    }

    companion object {
        internal const val TARGET_CROSSFADE_MILLIS = 16L
        internal const val TARGET_PHASE_SEARCH_MILLIS = 10L
        internal const val MIN_SEAM_MILLIS = 4L
        private const val QUIET_PHASE_RMS = 0.005f // ~ -46 dBFS
        private const val MIN_PHASE_CORRELATION = 0.1f

        fun none(edit: AudioEdit): AudioSplicePlan =
            AudioSplicePlan(edit, List(maxOf(0, edit.kept.size - 1)) { Seam(0, 0) })

        /**
         * Resolves per-seam crossfade lengths and NCC phase-alignment shifts once before streaming.
         * Falls back to zero phase shift when [readSlice] returns null or either edge is quiet.
         */
        fun resolve(
            edit: AudioEdit,
            sampleRate: Int,
            readSlice: ((AudioRange) -> ByteArray?)? = null,
            checkActive: () -> Unit = {},
        ): AudioSplicePlan {
            if (sampleRate <= 0 || edit.kept.size <= 1) return none(edit)
            val targetFade = maxOf(1L, sampleRate * TARGET_CROSSFADE_MILLIS / 1000L)
            val targetMaxShift = maxOf(0L, sampleRate * TARGET_PHASE_SEARCH_MILLIS / 1000L)
            val minSeam = minSeamFrames(sampleRate)

            val seams = List(edit.kept.size - 1) { index ->
                checkActive()
                val left = edit.kept[index]
                val right = edit.kept[index + 1]
                val availA = left.frames / 2L
                val availB = right.frames / 2L
                val fade = minOf(targetFade, availA, availB)
                if (fade < minSeam) {
                    Seam(0, 0)
                } else {
                    val fadeInt = fade.toInt()
                    val maxShift = minOf(targetMaxShift, availB - fade).toInt()
                    val shift = if (maxShift > 0 && readSlice != null) {
                        findBestPhaseShift(
                            tailRange = AudioRange(left.endExclusive - fade, left.endExclusive),
                            headRange = AudioRange(right.start, right.start + fade + maxShift),
                            fadeFrames = fadeInt,
                            maxShift = maxShift,
                            readSlice = readSlice,
                            checkActive = checkActive,
                        )
                    } else {
                        0
                    }
                    Seam(fadeInt, shift)
                }
            }
            return AudioSplicePlan(edit, seams)
        }

        private fun minSeamFrames(sampleRate: Int): Long =
            if (sampleRate <= 0) Long.MAX_VALUE else maxOf(16L, sampleRate * MIN_SEAM_MILLIS / 1000L)

        private fun findBestPhaseShift(
            tailRange: AudioRange,
            headRange: AudioRange,
            fadeFrames: Int,
            maxShift: Int,
            readSlice: (AudioRange) -> ByteArray?,
            checkActive: () -> Unit,
        ): Int {
            checkActive()
            val tailBytes = readSlice(tailRange) ?: return 0
            if (tailBytes.size != fadeFrames * 2) return 0
            val headBytes = readSlice(headRange) ?: return 0
            val headFrames = fadeFrames + maxShift
            if (headBytes.size != headFrames * 2) return 0

            val tail = ShortArray(fadeFrames) { i -> decodePcm16Sample(tailBytes, i * 2) }
            val head = ShortArray(headFrames) { i -> decodePcm16Sample(headBytes, i * 2) }

            var energyA = 0.0
            for (i in 0 until fadeFrames) {
                val v = tail[i].toDouble()
                energyA += v * v
            }
            if (sqrt(energyA / fadeFrames) / 32768.0 < QUIET_PHASE_RMS) return 0

            var energyBAll = 0.0
            for (i in 0 until headFrames) {
                val v = head[i].toDouble()
                energyBAll += v * v
            }
            if (sqrt(energyBAll / headFrames) / 32768.0 < QUIET_PHASE_RMS) return 0

            val coarseStride = if (fadeFrames >= 128) 4 else 1
            val coarseStep = if (maxShift >= 16) 4 else 1

            fun ncc(lag: Int, stride: Int): Double {
                var dot = 0.0
                var eA = 0.0
                var eB = 0.0
                var i = 0
                while (i < fadeFrames) {
                    val a = tail[i].toDouble()
                    val b = head[lag + i].toDouble()
                    dot += a * b
                    eA += a * a
                    eB += b * b
                    i += stride
                }
                val denom = sqrt(eA * eB)
                return if (denom <= 1e-9) 0.0 else dot / denom
            }

            var bestLag = 0
            var bestScore = Double.NEGATIVE_INFINITY
            var lag = 0
            while (lag <= maxShift) {
                checkActive()
                val score = ncc(lag, coarseStride)
                if (score > bestScore) {
                    bestScore = score
                    bestLag = lag
                }
                lag += coarseStep
            }
            if (maxShift % coarseStep != 0) {
                val score = ncc(maxShift, coarseStride)
                if (score > bestScore) {
                    bestScore = score
                    bestLag = maxShift
                }
            }

            val fineStart = maxOf(0, bestLag - coarseStep)
            val fineEnd = minOf(maxShift, bestLag + coarseStep)
            var refinedLag = 0
            var refinedScore = Double.NEGATIVE_INFINITY
            for (s in fineStart..fineEnd) {
                checkActive()
                val score = ncc(s, 1)
                if (score > refinedScore) {
                    refinedScore = score
                    refinedLag = s
                }
            }
            return if (refinedScore > MIN_PHASE_CORRELATION) refinedLag else 0
        }
    }
}
