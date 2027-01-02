package com.racinggame.app.render

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sin
import racing.core.Kart
import racing.core.Track

/**
 * Yellow arrows painted on the road ahead of the player in open streets, which show the way to the next checkpoints.
 * They stay where they are on the road, a new one appears far ahead as the kart drives over the nearest.
 */
internal class RoadArrows(private val ground: Ground, models: Models) {
    private val roots = models.loadMany("arrow", COUNT, shadows = false, inMirror = false).map { it.root }
    private val matrix = Transform()
    private var clock = 0f

    fun update(track: Track, kart: Kart, seconds: Float, shown: Boolean) {
        clock += seconds
        // The way goes on from where the kart is on the lap. After a missed checkpoint that is the checkpoint.
        val from = kart.travelled
        val first = ceil((from + NEAREST) / GAP) * GAP
        for ((k, root) in roots.withIndex()) {
            val at = first + k * GAP
            val i = track.indexAt(at.mod(track.length))
            val x = track.x[i]
            val z = track.z[i]
            // Not on a ramp, which has its own look, and not while the race is over.
            if (!shown || track.rampAt(x, z, i) > 0f) {
                ground.hide(root)
                continue
            }
            // It grows as it comes into view, and shrinks away under the kart.
            val size = minOf(1f, (at - from - NEAREST + 4f) / 4f, (from + NEAREST + COUNT * GAP - at) / GAP).coerceIn(0.02f, 1f)
            // A wave runs along them, away from the kart, so the eye follows it.
            val wave = 1f + 0.12f * sin(clock * 7f - (at / GAP) * 1.3f)
            ground.place(root, matrix.set(x, HEIGHT, z, yaw = atan2(track.dirX[i], track.dirZ[i]), scaleX = SIZE * size * wave, scaleY = 1f, scaleZ = SIZE * size * wave), i)
        }
    }

    private companion object {
        const val COUNT = 9

        /** Metres between two arrows, and from the kart to the nearest one. */
        const val GAP = 17f
        const val NEAREST = 7f
        const val SIZE = 1.5f

        /** Just above the paint of the zebra crossings and lane lines. */
        const val HEIGHT = Track.ROAD_HEIGHT + 0.09f
    }
}
