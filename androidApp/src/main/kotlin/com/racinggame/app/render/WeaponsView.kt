package com.racinggame.app.render

import racing.core.Kart
import racing.core.KartPose
import racing.core.Track
import racing.core.Weapons
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Gift boxes, plungers on ropes, toilets and boxing gloves on springs. */
internal class WeaponsView(private val ground: Ground, models: Models, weapons: Weapons, kartCount: Int) {
    private fun Models.roots(name: String, count: Int, shadows: Boolean = true) = loadMany(name, count, shadows).map { it.root }.toIntArray()

    private val boxes = models.roots("gift_box", weapons.boxes.size)
    private val plungers = models.roots("plunger", weapons.plungers.size)
    private val held = models.roots("plunger", kartCount)
    private val ropes = models.roots("rope", ROPES * PIECES, shadows = false)
    private val toilets = models.roots("toilet", weapons.toilets.size)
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
            if (boxSize[i] < 0.03f) ground.hide(boxes[i])
            else ground.place(boxes[i], matrix.set(box.x, 1.25f + sin(clock * 2.6f + i) * 0.18f, box.z, yaw = clock * 1.4f + i, scaleX = boxSize[i]), box.sample)
        }
        for (i in plungers.indices) {
            val plunger = weapons.plungers[i]
            if (!plunger.active) ground.hide(plungers[i])
            else if (plunger.pinned) {
                // Upside down on the road, still shaking from the slam, and it lets go with a pop at the end.
                val shake = sin(plunger.age * 34f) * 0.35f * exp(-plunger.age * 6f)
                val size = SIZE * minOf(1f, (Weapons.PIN_SECONDS - plunger.age) * 6f).coerceAtLeast(0.05f)
                ground.place(plungers[i], matrix.set(plunger.x, Track.ROAD_HEIGHT + INSIDE * SIZE, plunger.z, yaw = plunger.yaw, pitch = PI.toFloat() / 2 + shake, roll = shake * 0.6f, scaleX = size), plunger.sample)
            } else {
                val wobble = wobble(plunger.age)
                ground.place(plungers[i], matrix.set(plunger.x, FLIGHT, plunger.z, yaw = plunger.yaw + wobble, pitch = wobble * 0.6f, roll = plunger.age * 9f, scaleX = SIZE), plunger.sample)
            }
        }
        for (i in toilets.indices) {
            val toilet = weapons.toilets[i]
            if (!toilet.active) ground.hide(toilets[i])
            else {
                val facing = atan2(ground.track.dirX[toilet.sample], ground.track.dirZ[toilet.sample]) + PI.toFloat()
                val broken = toilet.brokenFor
                // Waddles on the road, looking at whoever comes. After a hit it flies up and turns over.
                val step = sin(toilet.age * 9f + i)
                val size = minOf(1f, toilet.age * 5f, Weapons.TOILET_SECONDS - toilet.age, (1.3f - broken) * 4f).coerceAtLeast(0.05f) * 1.15f
                val up = if (broken > 0f) 11f * broken - 9f * broken * broken else kotlin.math.abs(step) * 0.12f
                ground.place(
                    toilets[i],
                    matrix.set(toilet.x, Track.ROAD_HEIGHT + maxOf(0f, up), toilet.z, yaw = facing + broken * 5f, pitch = broken * 9f, roll = if (broken > 0f) 0f else step * 0.13f, scaleX = size),
                    toilet.sample,
                )
            }
        }
        for (i in held.indices) {
            if (i >= karts.size || karts[i].isOut) ground.hide(held[i])
            else if (karts[i].isPulled) {
                // On the side of the kart where the rope comes from.
                val pose = poses[i]
                val to = poses[karts[i].pulledBy]
                val yaw = atan2(pose.x - to.x, pose.z - to.z)
                val shake = sin(clock * 38f) * 0.02f
                ground.place(held[i], matrix.set(pose.x - sin(yaw) * STUCK_AT, pose.y + 1f, pose.z - cos(yaw) * STUCK_AT, yaw = yaw + shake, pitch = shake, scaleX = SIZE), pose.sample)
            } else ground.hide(held[i])
        }
        var rope = 0
        for (i in karts.indices) if (karts[i].isPulled && !karts[i].isOut && rope < ROPES) {
            val end = poses[i]
            drawRope(rope++, poses[karts[i].pulledBy], end.x, end.y + 1f, end.z, STUCK_AT + LENGTH - INSIDE, end.sample, tight = true)
        }
        for (plunger in weapons.plungers) if (plunger.active && plunger.pinned && rope < ROPES) {
            // From the top of the stick to the kart that is tied to it. Slack on the road until it is nearly all out.
            val from = poses[plunger.owner]
            val far = sqrt((from.x - plunger.x) * (from.x - plunger.x) + (from.z - plunger.z) * (from.z - plunger.z))
            drawRope(rope++, from, plunger.x, Track.ROAD_HEIGHT + (LENGTH - INSIDE) * SIZE, plunger.z, 0f, plunger.sample, tight = far > plunger.rope - 2f)
        }
        for (plunger in weapons.plungers) if (plunger.active && !plunger.pinned && rope < ROPES) {
            // It turns in the air, so the end of its stick is not always on the line to the one who threw it.
            val yaw = plunger.yaw + wobble(plunger.age)
            val stick = LENGTH - INSIDE
            drawRope(rope++, poses[plunger.owner], plunger.x - sin(yaw) * stick, FLIGHT, plunger.z - cos(yaw) * stick, 0f, plunger.sample, tight = false)
        }
        for (k in rope * PIECES until ropes.size) ground.hide(ropes[k])
        for (i in gloves.indices) {
            if (i < karts.size && karts[i].punchTime > 0f) drawPunch(i, karts[i], poses[i])
            else {
                ground.hide(gloves[i])
                ground.hide(arms[i])
            }
        }
    }

    /** From the nose of [from] to [gap] metres before a place, in short pieces that follow the road. */
    /** A plunger wobbles in the air like an arrow. */
    private fun wobble(age: Float) = sin(age * 22f) * 0.12f

    private fun drawRope(rope: Int, from: KartPose, endX: Float, endY: Float, endZ: Float, gap: Float, endSample: Int, tight: Boolean) {
        val dx = endX - from.x
        val dz = endZ - from.z
        val length = sqrt(dx * dx + dz * dz)
        val first = NOSE / length
        val last = 1f - gap / length
        if (length < 0.1f || last <= first) {
            for (k in 0 until PIECES) ground.hide(ropes[rope * PIECES + k])
            return
        }
        val startY = from.y + 0.9f
        // A flying rope swings, and a tight one trembles.
        fun high(t: Float) = startY + (endY - startY) * t + sin(t * PI.toFloat()) * if (tight) sin(clock * 45f) * 0.07f else sin(clock * 9f + t * 9f) * 0.3f
        val yaw = atan2(dx, dz)
        val step = (last - first) / PIECES
        var sample = from.sample
        for (k in 0 until PIECES) {
            val a = first + step * k
            val rise = high(a + step) - high(a)
            val flat = step * length
            val x = from.x + dx * a
            val z = from.z + dz * a
            sample = ground.track.nearest(x, z, if (k > PIECES / 2) endSample else sample)
            ground.place(ropes[rope * PIECES + k], matrix.set(x, high(a), z, yaw = yaw, pitch = -atan2(rise, flat), scaleX = 1f, scaleZ = sqrt(flat * flat + rise * rise) * 1.03f), sample)
        }
    }

    private fun drawPunch(i: Int, kart: Kart, pose: KartPose) {
        // Shoots out fast and comes back slower.
        val t = 1f - kart.punchTime / Weapons.PUNCH_SECONDS
        val reach = max(0.1f, if (t < 0.25f) sin(t / 0.25f * PI.toFloat() / 2) else cos((t - 0.25f) / 0.75f * PI.toFloat() / 2)) * 2.9f
        val side = kart.punchSide.toFloat()
        val yaw = pose.yaw + if (side > 0f) 0f else PI.toFloat()
        val leftX = cos(pose.yaw) * side
        val leftZ = -sin(pose.yaw) * side
        val y = pose.y + 1.15f
        ground.place(arms[i], matrix.set(pose.x + leftX * START, y, pose.z + leftZ * START, yaw = yaw, scaleX = reach, scaleY = 2.4f, scaleZ = 2.4f), pose.sample)
        ground.place(gloves[i], matrix.set(pose.x + leftX * (START + reach), y, pose.z + leftZ * (START + reach), yaw = yaw, scaleX = 1.15f), pose.sample)
    }

    private companion object {
        const val START = 0.7f
        const val SIZE = 1.25f

        /** From the cup of the plunger to the end of its stick. */
        const val LENGTH = 1.9f

        /** From the middle of a kart to the plunger on it, and to the start of a rope. */
        const val STUCK_AT = 1.9f
        const val NOSE = 1.2f

        /** So far a rope goes into the stick, so that no gap shows when the plunger shakes. */
        const val INSIDE = 0.4f
        const val FLIGHT = Track.ROAD_HEIGHT + 1.1f
        const val ROPES = 8

        /** Short pieces, so a rope follows hills. */
        const val PIECES = 10
    }
}
