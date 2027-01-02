package com.racinggame.app.render

import kotlin.math.PI
import kotlin.math.exp
import racing.core.Signs
import racing.core.Track

/**
 * The arrow signs that fence the turns in open streets. A standing one shows the way. A broken one is thrown the way the
 * kart drove, tumbles, lies on the ground for a moment and is gone, until a new one pops up in its place.
 */
internal class SignsView(private val ground: Ground, models: Models, signs: Signs) {
    private val left = models.loadMany("sign_left", maxOf(1, signs.all.count { it.pointsLeft }), shadows = true, inMirror = false).map { it.root }
    private val right = models.loadMany("sign_right", maxOf(1, signs.all.count { !it.pointsLeft }), shadows = true, inMirror = false).map { it.root }

    /** Which model each sign is, and how much of its full size it has: a new one grows out of the ground. */
    private val roots = run {
        var lefts = 0
        var rights = 0
        signs.all.map { if (it.pointsLeft) left[lefts++] else right[rights++] }
    }
    private val size = FloatArray(signs.all.size) { 1f }

    /** What was last done with each sign's model, so that the many boards that just stand there cost nothing. */
    private val shown = ByteArray(signs.all.size) { MOVING }
    private val matrix = Transform()

    init {
        // Where the track has no signs, the one copy of each model that had to be loaded is out of sight.
        for (root in left + right) ground.hide(root)
    }

    fun update(signs: Signs, seconds: Float, cameraX: Float, cameraZ: Float) {
        // A later race on the same streets has the same signs. Anything else is left alone.
        if (signs.all.size != roots.size) return
        for ((k, sign) in signs.all.withIndex()) {
            val root = roots[k]
            val dx = sign.x - cameraX
            val dz = sign.z - cameraZ
            // Far boards are too small to read, and each one would be drawn again for the shadows.
            if (dx * dx + dz * dz > FAR * FAR) {
                if (shown[k] != HIDDEN) ground.hide(root)
                shown[k] = HIDDEN
                size[k] = if (sign.stands) 1f else 0.05f
                continue
            }
            if (sign.stands) {
                if (shown[k] == STANDS) continue
                size[k] += (1f - size[k]) * (1f - exp(-9f * seconds))
                if (size[k] > 0.995f) size[k] = 1f
                ground.place(root, matrix.set(sign.x, GROUND, sign.z, yaw = sign.yaw, scaleX = size[k]), sign.sample)
                shown[k] = if (size[k] == 1f) STANDS else MOVING
                continue
            }
            size[k] = 0.05f
            val t = sign.broken
            if (t > GONE) {
                if (shown[k] != HIDDEN) ground.hide(root)
                shown[k] = HIDDEN
                continue
            }
            shown[k] = MOVING
            // Thrown ahead and up, it turns over and over, lands flat and slides to a stop.
            val air = minOf(t, LANDS)
            val slide = if (t > LANDS) (1f - exp(-(t - LANDS) * 4f)) / 4f else 0f
            val far = (air + slide) * THROWN
            val up = maxOf(0f, UP * air - UP / LANDS * air * air)
            val turn = if (t < LANDS) t / LANDS * TURNS * 2f * PI.toFloat() else 0f
            val flat = PI.toFloat() / 2
            val shrink = ((GONE - t) / 0.4f).coerceIn(0.02f, 1f)
            ground.place(root, matrix.set(sign.x + sign.flyX * far, GROUND + up + 0.1f, sign.z + sign.flyZ * far, yaw = sign.yaw + t * 2.5f, pitch = flat + turn, scaleX = shrink), sign.sample)
        }
    }

    private companion object {
        const val GROUND = Track.ROAD_HEIGHT

        /** Boards further than this from the camera are not drawn, in metres. */
        const val FAR = 170f

        const val MOVING: Byte = 0
        const val STANDS: Byte = 1
        const val HIDDEN: Byte = 2

        /** Seconds until a broken sign lands, and until it is gone. */
        const val LANDS = 0.7f
        const val GONE = 2.6f

        /** How much of the kart's speed it is thrown with, how fast it goes up in m/s, and how often it turns over in the air. */
        const val THROWN = 0.45f
        const val UP = 9f
        const val TURNS = 1.5f
    }
}
