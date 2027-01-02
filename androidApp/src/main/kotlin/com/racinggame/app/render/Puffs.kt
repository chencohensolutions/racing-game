package com.racinggame.app.render

import com.google.android.filament.gltfio.FilamentInstance
import racing.core.EventType
import racing.core.GameRandom
import racing.core.Kart
import racing.core.KartPose
import racing.core.OutStage
import kotlin.math.cos
import kotlin.math.sin

/** Fat cartoon smoke: solid white balls that pop up, grow and shrink away. Cheaper than see-through smoke. */
internal class Puffs(private val ground: Ground, copies: List<FilamentInstance>) {
    private class Puff(val entity: Int) {
        var x = 0f; var y = 0f; var z = 0f
        var speedX = 0f; var speedY = 0f; var speedZ = 0f
        var age = 1f; var life = 1f; var size = 1f
        var sample = 0
    }

    private val puffs = copies.map { Puff(it.root) }
    private val random = GameRandom(99)
    private val matrix = Transform()
    private val waiting = FloatArray(8)
    private var next = 0

    init {
        for (puff in puffs) hide(puff)
    }

    fun update(karts: List<Kart>, poses: List<KartPose>, seconds: Float) {
        for (i in karts.indices) trail(karts[i], poses[i], seconds)
        fade(seconds)
    }

    /** Water from a toilet, and then drops from the wet kart. */
    fun spray(pose: KartPose, many: Int) = repeat(many) { add(pose, 0f, 0f, 0.3f, if (many > 1) 10f else 3f, up = if (many > 1) 5f else 1.5f) }

    /** Moves what is in the air. */
    fun fade(seconds: Float) {
        for (puff in puffs) {
            if (puff.age >= puff.life) continue
            puff.age += seconds
            if (puff.age >= puff.life) {
                hide(puff)
                continue
            }
            puff.x += puff.speedX * seconds
            puff.y += puff.speedY * seconds
            puff.z += puff.speedZ * seconds
            val t = puff.age / puff.life
            // Pops up quickly, then shrinks.
            val size = puff.size * if (t < 0.3f) 0.4f + t * 2f else (1f - t) / 0.7f
            ground.place(puff.entity, matrix.set(puff.x, puff.y, puff.z, scaleX = size.coerceAtLeast(0.02f)), puff.sample)
        }
    }

    fun burst(type: EventType, pose: KartPose) {
        when (type) {
            EventType.WALL_HIT, EventType.DRIFT_BURST -> repeat(4) { add(pose, 0f, -1f, 0.32f, 3f) }
            EventType.OUT -> repeat(8) { add(pose, 0f, 0f, 0.6f, 9f) }
            EventType.STUCK, EventType.UNSTUCK -> repeat(4) { add(pose, 0f, -1.6f, 0.28f, 6f) }
            EventType.PUNCH_HIT -> repeat(4) { add(pose, 0f, 0f, 0.3f, 7f) }
            EventType.PICK_UP, EventType.CATCH -> repeat(4) { add(pose, 0f, 1f, 0.25f, 6f) }
            EventType.SWIRL -> repeat(5) { add(pose, 0f, 0f, 0.35f, 6f) }
            EventType.HONK -> repeat(3) { add(pose, 0f, 2f, 0.28f, 4f) }
            EventType.BOOST_START -> repeat(3) { add(pose, 0f, -2f, 0.38f, 2f) }
            else -> {}
        }
    }

    private fun trail(kart: Kart, pose: KartPose, seconds: Float) {
        val each = when {
            kart.outStage == OutStage.DRAGGING -> 0.16f
            kart.isOut -> return
            kart.swirling || kart.sliding -> 0.05f
            kart.boosting -> 0.05f
            kart.drift != 0 -> 0.07f
            kart.onGrass -> 0.1f
            else -> return
        }
        waiting[kart.id] += seconds
        if (waiting[kart.id] < each) return
        waiting[kart.id] = 0f
        val side = if (kart.boosting) 0f else if (random.next() < 0.5f) -0.9f else 0.9f
        add(pose, side, -1.7f, 0.26f, 1f)
    }

    /** [side] and [ahead] are metres from the middle of the kart. */
    private fun add(pose: KartPose, side: Float, ahead: Float, size: Float, spread: Float, up: Float = 0f) {
        val puff = puffs[next]
        next = (next + 1) % puffs.size
        val s = sin(pose.yaw)
        val c = cos(pose.yaw)
        puff.sample = pose.sample
        puff.x = pose.x + c * side + s * ahead
        puff.y = pose.y + 0.35f
        puff.z = pose.z - s * side + c * ahead
        puff.speedX = (random.next() - 0.5f) * spread
        puff.speedY = 0.8f + random.next() * (1.2f + up)
        puff.speedZ = (random.next() - 0.5f) * spread
        puff.size = size * (0.75f + random.next() * 0.5f)
        puff.life = 0.45f + random.next() * 0.3f
        puff.age = 0f
    }

    private fun hide(puff: Puff) {
        puff.age = puff.life
        ground.hide(puff.entity)
    }
}
