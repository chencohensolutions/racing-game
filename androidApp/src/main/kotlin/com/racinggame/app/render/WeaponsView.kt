package com.racinggame.app.render

import com.google.android.filament.TransformManager
import racing.core.Kart
import racing.core.KartPose
import racing.core.Track
import racing.core.Weapons
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Gift boxes, rolling watermelons, grease and boxing gloves on springs. */
internal class WeaponsView(private val transforms: TransformManager, models: Models, weapons: Weapons, kartCount: Int) {
    private fun Models.roots(name: String, count: Int, shadows: Boolean = true) = loadMany(name, count, shadows).map { it.root }.toIntArray()

    private val boxes = models.roots("gift_box", weapons.boxes.size)
    private val melons = models.roots("melon", weapons.melons.size)
    private val puddles = models.roots("puddle", weapons.puddles.size, shadows = false)
    private val gloves = models.roots("glove", kartCount)
    private val arms = models.roots("arm", kartCount, shadows = false)
    private val boxSize = FloatArray(boxes.size)
    private val matrix = Transform()
    private var clock = 0f

    fun update(weapons: Weapons, karts: List<Kart>, poses: List<KartPose>, seconds: Float) {
        clock += seconds
        for (i in boxes.indices) {
            val box = weapons.boxes[i]
            boxSize[i] = ease(boxSize[i], if (box.isThere) 1f else 0f, if (box.isThere) 7f else 25f, seconds)
            if (boxSize[i] < 0.03f) hide(boxes[i])
            else move(boxes[i], matrix.set(box.x, 1.25f + sin(clock * 2.6f + i) * 0.18f, box.z, yaw = clock * 1.4f + i, scaleX = boxSize[i]))
        }
        for (i in melons.indices) {
            val melon = weapons.melons[i]
            if (!melon.active) hide(melons[i])
            else {
                val bounce = kotlin.math.abs(sin(melon.age * 9f)) * 0.5f
                move(melons[i], matrix.set(melon.x, Track.ROAD_HEIGHT + 0.65f + bounce, melon.z, yaw = melon.yaw, pitch = melon.age * 16f, scaleX = 1.15f))
            }
        }
        for (i in puddles.indices) {
            val puddle = weapons.puddles[i]
            if (!puddle.active) hide(puddles[i])
            else {
                val left = Weapons.PUDDLE_SECONDS - puddle.age
                val size = minOf(1f, puddle.age * 5f, left).coerceAtLeast(0.05f) * 1.15f
                // Each puddle lies at its own height, so two of them never flicker where they overlap.
                move(puddles[i], matrix.set(puddle.x, Track.ROAD_HEIGHT + 0.01f + i * 0.004f, puddle.z, yaw = i * 1.1f, scaleX = size))
            }
        }
        for (i in gloves.indices) drawPunch(i, karts[i], poses[i])
    }

    private fun drawPunch(i: Int, kart: Kart, pose: KartPose) {
        if (kart.punchTime <= 0f) {
            hide(gloves[i])
            hide(arms[i])
            return
        }
        // Shoots out fast and comes back slower.
        val t = 1f - kart.punchTime / Weapons.PUNCH_SECONDS
        val reach = max(0.1f, if (t < 0.25f) sin(t / 0.25f * PI.toFloat() / 2) else cos((t - 0.25f) / 0.75f * PI.toFloat() / 2)) * 2.9f
        val side = kart.punchSide.toFloat()
        val yaw = pose.yaw + if (side > 0f) 0f else PI.toFloat()
        val leftX = cos(pose.yaw) * side
        val leftZ = -sin(pose.yaw) * side
        val y = pose.y + 1.15f
        move(arms[i], matrix.set(pose.x + leftX * START, y, pose.z + leftZ * START, yaw = yaw, scaleX = reach, scaleY = 2.4f, scaleZ = 2.4f))
        move(gloves[i], matrix.set(pose.x + leftX * (START + reach), y, pose.z + leftZ * (START + reach), yaw = yaw, scaleX = 1.15f))
    }

    private fun move(entity: Int, to: FloatArray) = transforms.setTransform(transforms.getInstance(entity), to)

    private fun hide(entity: Int) = move(entity, matrix.set(0f, -500f, 0f, scaleX = 0.02f))

    private companion object {
        const val START = 0.7f
    }
}
