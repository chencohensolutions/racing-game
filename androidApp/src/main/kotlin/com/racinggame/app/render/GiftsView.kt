package com.racinggame.app.render

import racing.core.DogStage
import racing.core.Gifts
import racing.core.Item
import racing.core.Kart
import racing.core.KartPose
import racing.core.Race
import racing.core.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Gift bubbles with their gift inside, stray dogs, and every gift at work: an umbrella over a kart, an anvil in the
 * sky, a dog on somebody's face.
 *
 * Each kind of gift has a small stock of copies of its model. Every frame starts with none of them in use, each thing
 * that shows one takes the next copy, and the rest are put away.
 */
internal class GiftsView(private val ground: Ground, models: Models, race: Race) {
    private class Stock(val roots: IntArray) {
        var used = 0
        var usedBefore = 0
    }

    private fun Models.stock(name: String, count: Int, shadows: Boolean = true, bubble: Boolean = false) =
        Stock((if (bubble) loadBubbles(name, count) else loadMany(name, count, shadows)).map { it.root }.toIntArray())

    private val kartCount = race.karts.size
    private val gifts = Item.entries.map { item -> if (item == Item.NONE) Stock(IntArray(0)) else models.stock(modelOf(item), COPIES) }
    private val shells = models.stock("bubble", race.weapons.boxes.size + race.gifts.jacks.size + kartCount, bubble = true)
    private val hearts = models.stock("heart", kartCount * HEARTS, shadows = false)
    private val lines = models.stock("line", kartCount, shadows = false)
    private val gloves = models.stock("glove", race.gifts.jacks.size)
    private val all = gifts + listOf(shells, hearts, lines, gloves)
    private val boxSize = FloatArray(race.weapons.boxes.size)
    private val flat = FloatArray(kartCount)
    private val matrix = Transform()
    private var clock = 0f
    private var watched = -1
    private var cameraX = 0f
    private var cameraZ = 0f

    /** How flat a kart is under an anvil, 0 to 1, for the one who draws the kart. */
    fun flatness(kart: Int): Float = if (kart < flat.size) flat[kart] else 0f

    /**
     * [watched] is the kart the camera follows, and the camera is at [cameraX], [cameraZ] on the plan.
     * A cloud or an umbrella over another kart right in front of the camera would fill the screen, so it shrinks away there.
     */
    fun update(race: Race, poses: List<KartPose>, seconds: Float, watched: Int = -1, cameraX: Float = 0f, cameraZ: Float = 0f) {
        this.watched = watched
        this.cameraX = cameraX
        this.cameraZ = cameraZ
        clock += seconds
        for (stock in all) stock.used = 0
        drawBoxes(race, seconds)
        for (jack in race.gifts.jacks) if (jack.active) {
            if (jack.sprung <= 0f) {
                // It looks like any other gift bubble, only a little too eager.
                val size = minOf(1f, jack.age * 5f, (Gifts.JACK_SECONDS - jack.age) * 3f)
                bubble(jack.shows, jack.x, BUBBLE_HEIGHT + sin(clock * 2.6f) * 0.15f, jack.z, jack.sample, size, clock * 1.4f, shake = sin(clock * 31f) * 0.05f)
            } else {
                // The lid is off: a fist on a spring.
                val out = (jack.sprung / 0.12f).coerceAtMost(1f) * (1f - ((jack.sprung - 0.8f) / 0.4f).coerceIn(0f, 1f))
                val high = 3.2f * out
                draw(gloves, matrix.set(jack.x, Track.ROAD_HEIGHT + high, jack.z, roll = PI.toFloat() / 2, scaleX = 1.5f * maxOf(0.05f, out)), jack.sample)
                draw(Item.POGO, matrix.set(jack.x, Track.ROAD_HEIGHT + high / 2, jack.z, scaleX = 0.8f, scaleY = maxOf(0.05f, high / 1.4f), scaleZ = 0.8f), jack.sample)
            }
        }
        for (trampoline in race.gifts.trampolines) if (trampoline.active) {
            val size = minOf(1f, trampoline.age * 5f, (Gifts.TRAMPOLINE_SECONDS - trampoline.age) * 3f).coerceAtLeast(0.05f) * TRAMPOLINE_SIZE
            // It swings up and down after somebody jumped on it.
            val swing = 1f - 0.5f * exp(-trampoline.sprung * 7f) * cos(trampoline.sprung * 26f)
            draw(Item.TRAMPOLINE, matrix.set(trampoline.x, Track.ROAD_HEIGHT + 0.32f * size * swing, trampoline.z, scaleX = size, scaleY = size * swing, scaleZ = size), trampoline.sample)
        }
        for (anvil in race.gifts.anvils) if (anvil.active) {
            val left = (1f - anvil.age / Gifts.ANVIL_FALLS).coerceAtLeast(0f)
            val target = poses[anvil.target]
            val rest = if (anvil.hit) target.y + 0.95f else Track.ROAD_HEIGHT + 0.85f
            val gone = ((anvil.age - Gifts.ANVIL_FALLS - Gifts.ANVIL_STAYS + 0.25f) / 0.25f).coerceIn(0f, 1f)
            draw(Item.ANVIL, matrix.set(anvil.x, rest + ANVIL_FROM * left * left, anvil.z, yaw = target.yaw + left * 3f, scaleX = ANVIL_SIZE * (1f - gone).coerceAtLeast(0.05f)), anvil.sample)
        }
        for (kart in race.karts) {
            // A later race can have more karts than the one this was made for.
            if (kart.id >= flat.size) continue
            flat[kart.id] = ease(flat[kart.id], if (kart.flat > 0f && !kart.isOut) 1f else 0f, 18f, seconds)
            drawDog(race, kart, poses)
            if (!kart.isOut) drawEffects(race, kart, poses)
        }
        for (stock in all) {
            for (i in stock.used until stock.usedBefore) ground.hide(stock.roots[i])
            stock.usedBefore = stock.used
        }
    }

    private fun drawBoxes(race: Race, seconds: Float) {
        val track = ground.track
        for ((i, box) in race.weapons.boxes.withIndex()) {
            boxSize[i] = ease(boxSize[i], if (box.isThere) 1f else 0f, if (box.isThere) 7f else 25f, seconds)
            val size = boxSize[i]
            if (size < 0.03f) continue
            if (box.isStray) {
                // A stray dog beside the road. It looks at the road, wags and hops to be seen.
                val side = if (track.offsetAt(box.x, box.z, box.sample) > 0f) -1f else 1f
                val yaw = atan2(track.dirX[box.sample], track.dirZ[box.sample]) + side * PI.toFloat() / 2
                val hop = abs(sin(clock * 5f + i)) * 0.35f
                draw(Item.DOG, matrix.set(box.x, STRAY_SIZE * 0.72f + hop, box.z, yaw = yaw + sin(clock * 2f + i) * 0.4f, roll = sin(clock * 14f + i) * 0.1f, scaleX = STRAY_SIZE * size), box.sample)
                continue
            }
            val y = (if (box.isInTheAir) box.height + AIR_HEIGHT else BUBBLE_HEIGHT) + sin(clock * 2.6f + i) * 0.15f
            bubble(box.item, box.x, y, box.z, box.sample, size, clock * 1.4f + i)
        }
    }

    private fun bubble(item: Item, x: Float, y: Float, z: Float, sample: Int, size: Float, turn: Float, shake: Float = 0f) {
        val fit = FITS[item.ordinal]
        val inside = matrix.set(x, y, z, yaw = turn, pitch = 0.25f, roll = shake, scaleX = fit[3] * size)
        // The model's middle, not its own zero point, goes to the middle of the bubble.
        for (axis in 0..2) inside[12 + axis] -= inside[axis] * fit[0] + inside[4 + axis] * fit[1] + inside[8 + axis] * fit[2]
        draw(item, inside, sample)
        draw(shells, matrix.set(x, y, z, roll = shake, scaleX = BUBBLE_SIZE * size), sample)
    }

    /** The dog rides on the tail of whoever took it along, runs over to somebody, hugs and licks, and runs home. */
    private fun drawDog(race: Race, kart: Kart, poses: List<KartPose>) {
        val home = poses[kart.id]
        if (kart.dogStage == DogStage.HOME) {
            var has = false
            for (slot in 0 until kart.giftCount) if (kart.gift(slot) == Item.DOG) has = true
            if (!has || kart.isOut) return
            on(Item.DOG, home, 0f, DOG_RIDES_UP + abs(sin(clock * 6f + kart.id)) * 0.12f, DOG_RIDES_BACK, scale = 0.9f, roll = sin(clock * 13f) * 0.08f)
            return
        }
        val there = poses[kart.dogTo]
        if (kart.dogStage == DogStage.HUGGING) {
            // On the hood, face to face with the driver, all over them.
            val lick = sin(clock * 21f)
            on(Item.DOG, there, 0f, 2.05f + abs(lick) * 0.12f, 0.75f, yaw = PI.toFloat(), pitch = -0.25f + lick * 0.18f, roll = sin(clock * 15f) * 0.2f, scale = 1.1f)
            return
        }
        // Long leaps from one kart to the other.
        var t = 1f - (kart.dog / Gifts.DOG_RUNS).coerceIn(0f, 1f)
        if (kart.dogStage == DogStage.RETURNING) t = 1f - t
        val x = home.x + (there.x - home.x) * t
        val z = home.z + (there.z - home.z) * t
        val y = home.y + DOG_RIDES_UP + (there.y + 2.05f - home.y - DOG_RIDES_UP) * t + abs(sin(t * PI.toFloat() * 2f)) * 1.6f
        val away = atan2(there.x - home.x, there.z - home.z) + if (kart.dogStage == DogStage.RETURNING) PI.toFloat() else 0f
        draw(Item.DOG, matrix.set(x, y, z, yaw = away, pitch = cos(t * PI.toFloat() * 2f) * 0.5f, scaleX = 1f), if (t < 0.5f) home.sample else there.sample)
    }

    private fun drawEffects(race: Race, kart: Kart, poses: List<KartPose>) {
        val pose = poses[kart.id]
        val k = kart.id
        if (kart.pogo > 0f) {
            // From the road up to the kart, however high that is by now.
            val high = pose.y + 0.35f - Track.ROAD_HEIGHT
            val thin = 1f / sqrt(maxOf(0.5f, high))
            draw(Item.POGO, matrix.set(pose.x, Track.ROAD_HEIGHT + high / 2, pose.z, yaw = pose.yaw, scaleX = 1.2f * thin, scaleY = high / 1.42f, scaleZ = 1.2f * thin), pose.sample)
        }
        if (kart.umbrella > 0f) {
            val open = minOf(1f, (Gifts.UMBRELLA_SECONDS - kart.umbrella) * 6f, kart.umbrella * 4f).coerceAtLeast(0.05f)
            on(Item.UMBRELLA, pose, 0f, 3.55f, -0.2f, pitch = sin(clock * 3f + k) * 0.08f, roll = sin(clock * 2.3f + k) * 0.1f, scale = 1.6f * open * inView(k, pose))
        }
        if (kart.rocket > 0f) {
            val shake = sin(clock * 47f + k) * 0.05f
            on(Item.ROCKET, pose, shake, 1.75f + shake, -1.55f, pitch = -0.12f, roll = clock * 9f, scale = 1.5f)
        }
        if (kart.rained > 0f) {
            val size = minOf(1f, (Gifts.RAIN_SECONDS - kart.rained) * 4f, kart.rained * 3f).coerceAtLeast(0.05f)
            on(Item.CLOUD, pose, sin(clock * 1.7f + k) * 0.25f, 3.6f + sin(clock * 3f + k) * 0.12f, 0.1f, scale = 1.25f * size * inView(k, pose))
        }
        if (kart.bubble > 0f) {
            // It trembles when it is about to burst.
            val tired = if (kart.bubble < 2f) sin(clock * 30f) * 0.05f else 0f
            val size = minOf(1f, (Gifts.BUBBLE_SECONDS - kart.bubble) * 6f) * (KART_BUBBLE + tired + sin(clock * 4f + k) * 0.04f)
            draw(shells, matrix.set(pose.x, pose.y + 1.25f, pose.z, yaw = pose.yaw, scaleX = size * 0.92f, scaleY = size * 0.82f, scaleZ = size * 1.12f), pose.sample)
        }
        if (kart.tuba > 0f) {
            val blast = 1f + 0.3f * abs(sin(clock * 38f))
            on(Item.TUBA, pose, 0.55f, 2.7f, 0.5f, pitch = 0.9f, scale = 1.5f * blast)
        }
        if (kart.mirrored > 0f) on(Item.GLASSES, pose, 0f, 2.42f + sin(clock * 5f) * 0.05f, 0.78f, roll = sin(clock * 7f) * 0.25f, scale = 1.25f)
        if (kart.remote > 0f) on(Item.REMOTE, pose, 0f, 4.1f + sin(clock * 6f) * 0.15f, 0f, yaw = clock * 5f, scale = 1.3f)
        if (kart.steering > 0f) on(Item.REMOTE, pose, 0f, 3.5f, 0.3f, pitch = 0.5f, scale = 0.8f)
        if (kart.love > 0f) {
            val size = minOf(1f, (Gifts.LOVE_SECONDS - kart.love) * 5f, kart.love * 3f).coerceAtLeast(0.05f)
            for (h in 0 until HEARTS) {
                val turn = clock * 2.4f + h * 2f * PI.toFloat() / HEARTS
                draw(hearts, at(pose, sin(turn) * 0.9f, 3.6f + sin(clock * 3f + h * 2f) * 0.25f, cos(turn) * 0.9f, yaw = clock * 3f + h, scale = 0.55f * size), pose.sample)
            }
        }
        if (kart.tornado > 0f) {
            val t = 1f - kart.tornado / Gifts.TORNADO_SHOWS
            val size = TORNADO_SIZE * sqrt(sin(t * PI.toFloat()).coerceAtLeast(0.01f))
            draw(Item.TORNADO, matrix.set(pose.x, Track.ROAD_HEIGHT + 0.72f * size, pose.z, yaw = clock * 15f, roll = sin(clock * 9f) * 0.08f, scaleX = size * 1.5f, scaleY = size, scaleZ = size * 1.5f), pose.sample)
        }
        if (kart.rod > 0f) {
            // The line, and what is on the hook, on its way over.
            val from = poses[kart.rodTo]
            val t = 1f - kart.rod / Gifts.ROD_SHOWS
            val dx = from.x - pose.x
            val dz = from.z - pose.z
            val dy = from.y - pose.y - 0.6f
            val far = sqrt(dx * dx + dz * dz)
            draw(lines, matrix.set(pose.x, pose.y + 2.6f, pose.z, yaw = atan2(dx, dz), pitch = -atan2(dy, far), scaleX = 1f, scaleZ = sqrt(far * far + dy * dy)), pose.sample)
            draw(kart.rodItem, matrix.set(from.x - dx * t, from.y + 2f + (pose.y + 0.6f - from.y) * t + sin(t * PI.toFloat()) * 1.5f, from.z - dz * t, yaw = clock * 8f, scaleX = 1f), if (t < 0.5f) from.sample else pose.sample)
        }
    }

    /** A matrix for something that rides along with a kart: [side] to its left, [up] and [ahead] of its middle. */
    private fun at(pose: KartPose, side: Float, up: Float, ahead: Float, yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f, scale: Float = 1f): FloatArray {
        val s = sin(pose.yaw)
        val c = cos(pose.yaw)
        return matrix.set(pose.x + c * side + s * ahead, pose.y + up, pose.z - s * side + c * ahead, yaw = pose.yaw + yaw, pitch = pitch, roll = roll, scaleX = scale)
    }

    /** 1 for something big over a kart, less when it hangs in front of the camera and is not the player's own. */
    private fun inView(k: Int, pose: KartPose): Float {
        if (k == watched) return 1f
        val dx = pose.x - cameraX
        val dz = pose.z - cameraZ
        return ((sqrt(dx * dx + dz * dz) - TOO_NEAR) / NEAR_FADE).coerceIn(0.02f, 1f)
    }

    private fun on(item: Item, pose: KartPose, side: Float, up: Float, ahead: Float, yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f, scale: Float = 1f) =
        draw(item, at(pose, side, up, ahead, yaw, pitch, roll, scale), pose.sample)

    private fun draw(item: Item, onPlan: FloatArray, sample: Int) = draw(gifts[item.ordinal], onPlan, sample)

    private fun draw(stock: Stock, onPlan: FloatArray, sample: Int) {
        // With all copies in use, one more is simply not shown.
        if (stock.used < stock.roots.size) ground.place(stock.roots[stock.used++], onPlan, sample)
    }

    private companion object {
        /** Copies of each gift: in bubbles, and at work on karts. */
        const val COPIES = 16
        const val HEARTS = 3

        /** A bubble is as wide as a kart, so its gift reads from far away. */
        const val BUBBLE_SIZE = 1.45f

        /** Big things over other karts are gone this close to the camera, in metres, and whole again [NEAR_FADE] further. */
        const val TOO_NEAR = 4.5f
        const val NEAR_FADE = 4f
        /** The gift's corners stay this far from the bubble's middle (the bubble's skin is at [BUBBLE_SIZE]). */
        const val INSIDE_REACH = 1.3f
        const val INSIDE_MOST = 1.25f
        const val BUBBLE_HEIGHT = 1.75f

        /** A bubble in the air hangs where the driver's hands are when the kart is at the height to reach it. */
        const val AIR_HEIGHT = 1.3f
        const val STRAY_SIZE = 1.5f
        const val TRAMPOLINE_SIZE = 2.2f
        const val ANVIL_SIZE = 1.7f
        const val ANVIL_FROM = 24f
        const val KART_BUBBLE = 2.7f
        const val TORNADO_SIZE = 3.4f
        const val DOG_RIDES_UP = 1.75f
        const val DOG_RIDES_BACK = -1.25f

        fun modelOf(item: Item) = when (item) {
            Item.PLUNGER -> "plunger"
            Item.TOILET -> "toilet"
            Item.CLOUD -> "gift_cloud"
            else -> "gift_" + item.name.lowercase()
        }

        /** The plunger and the toilet were not made to fit in a bubble. */
        /**
         * Where the middle of each gift's model is and how far its corners reach from there,
         * measured from the models, so that every gift sits in the middle of its bubble and fits in it.
         */
        private val FITS = Item.entries.map { item ->
            when (item) {
                Item.PLUNGER -> fit(0.00f, 0.05f, -0.72f, 1.17f)
                Item.TOILET -> fit(0.00f, 1.02f, -0.02f, 1.55f)
                Item.POGO -> fit(0.00f, 0.08f, 0.00f, 0.94f)
                Item.UMBRELLA -> fit(0.00f, -0.09f, 0.00f, 1.53f)
                Item.ROCKET -> fit(0.00f, 0.09f, -0.07f, 1.04f)
                Item.ANVIL -> fit(-0.16f, -0.07f, 0.00f, 1.01f)
                Item.CLOUD -> fit(0.01f, -0.09f, 0.05f, 1.29f)
                Item.TRAMPOLINE -> fit(0.00f, -0.10f, 0.00f, 1.22f)
                Item.BUBBLE -> fit(-0.03f, 0.01f, 0.00f, 1.02f)
                Item.TUBA -> fit(0.00f, 0.02f, 0.00f, 1.22f)
                Item.GLASSES -> fit(0.00f, 0.00f, -0.18f, 1.04f)
                Item.REMOTE -> fit(0.12f, 0.25f, 0.03f, 0.98f)
                Item.ROD -> fit(-0.07f, -0.03f, 0.02f, 0.85f)
                Item.POTION -> fit(-0.00f, 0.10f, 0.03f, 1.07f)
                Item.JACK -> fit(0.12f, 0.07f, -0.09f, 1.08f)
                Item.TORNADO -> fit(0.13f, -0.02f, 0.01f, 1.41f)
                Item.DOG -> fit(0.00f, -0.05f, 0.01f, 1.16f)
                else -> fit(0f, 0f, 0f, 1f)
            }
        }

        private fun fit(x: Float, y: Float, z: Float, reach: Float) = floatArrayOf(x, y, z, minOf(INSIDE_MOST, INSIDE_REACH / reach))
    }
}
