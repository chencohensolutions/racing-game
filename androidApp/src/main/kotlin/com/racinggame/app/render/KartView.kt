package com.racinggame.app.render

import com.google.android.filament.TransformManager
import com.google.android.filament.gltfio.FilamentAsset
import racing.core.Face
import racing.core.Kart
import racing.core.KartPose
import racing.core.OutStage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** One kart on the screen, with all the silly movement that the race logic does not care about. */
internal class KartView(private val transforms: TransformManager, private val ground: Ground, model: FilamentAsset, private val number: Int) {
    // Keep entities, never instances: Filament moves instances around in memory, and an old one points at another object.
    private class Part(transforms: TransformManager, val entity: Int) {
        private val rest = transforms.getTransform(transforms.getInstance(entity), null)
        val x = rest[12]
        val y = rest[13]
        val z = rest[14]
    }

    private fun part(model: FilamentAsset, name: String) = Part(transforms, model.getFirstEntityByName(name))

    private val root = model.root
    private val body = part(model, "body")
    private val driver = part(model, "driver")
    private val eyes = part(model, "eyes")
    private val frontWheels = listOf(part(model, "wheel_fl"), part(model, "wheel_fr"))
    private val backWheels = listOf(part(model, "wheel_bl"), part(model, "wheel_br"))

    private val matrix = Transform()
    private val flip = Transform()
    private val product = FloatArray(16)
    private var clock = number * 1.7f
    private var frontSpin = 0f
    private var backSpin = 0f
    private var driftYaw = 0f
    private var stretch = 0f
    private var wasHigh = false
    private var landing = 0f
    private var eyeSize = 1f
    private var eyeOpen = 1f

    /** For a race with fewer karts. */
    fun hide() = ground.hide(root)

    fun update(kart: Kart, pose: KartPose, seconds: Float) {
        clock += seconds
        val speedShare = (abs(kart.speed) / 34f).coerceIn(0f, 1.4f)
        driftYaw = ease(driftYaw, -kart.drift * 0.32f, 8f, seconds)
        stretch = ease(stretch, if (kart.boosting) 0.14f else 0f, 10f, seconds)

        // Squash on landing, stretch while boosting.
        if (wasHigh && kart.height <= 0.02f) landing = 1f
        wasHigh = kart.height > 0.15f
        landing = ease(landing, 0f, 7f, seconds)
        val squash = landing * 0.3f * sin(landing * HALF_TURN)
        ground.place(
            root,
            matrix.set(
                pose.x, pose.y, pose.z, yaw = pose.yaw + driftYaw, pitch = pose.pitch * cos(pose.yaw - kart.roadYaw),
                scaleX = 1f + squash - stretch * 0.4f,
                scaleY = 1f - squash - stretch * 0.4f,
                scaleZ = 1f + squash + stretch,
            ),
            pose.sample,
        )
        val roll = rollOf(kart)
        val upsideDown = (1f - cos(roll)) / 2f
        flip.set(0f, upsideDown * roofHeight(kart) + abs(sin(roll)) * 0.6f, 0f, roll = roll)

        // The body leans out of a turn, the driver leans into it, and both jiggle with the engine.
        val rough = if (kart.onGrass && !kart.isOut) 4f else 1f
        val jiggle = if (kart.isOut) 0f else sin(clock * 31f) * 0.012f * rough * (1.2f - speedShare * 0.5f)
        val lean = -kart.steer * 0.1f * speedShare
        val nose = if (kart.boosting) -0.09f else 0f
        place(body, 0f, jiggle, 0f, nose, lean)
        if (kart.isOut && kart.outStage != OutStage.FLYING) {
            moveDriverOnFoot(kart)
        } else {
            val nod = sin(clock * 9f) * 0.03f * speedShare
            val whirl = if (kart.swirling || kart.sliding) sin(clock * 17f) * 0.3f else 0f
            place(driver, -kart.steer * 0.05f, jiggle * 2f, -kart.steer * 0.35f, nod + nose, kart.steer * 0.2f * speedShare + whirl)
        }
        updateEyes(kart, jiggle, nose, lean, seconds)

        // Wheels keep spinning in the air, which looks silly when the kart is on its roof.
        val rolling = if (kart.isOut) maxOf(0f, 22f * (1f - kart.outProgress) * upsideDown) else kart.speed
        frontSpin = turn(frontSpin, rolling * seconds / FRONT_RADIUS)
        backSpin = turn(backSpin, rolling * seconds / BACK_RADIUS * if (kart.boosting) 1.5f else 1f)
        for (wheel in frontWheels) place(wheel, 0f, 0f, -kart.steer * 0.5f, frontSpin, 0f)
        for (wheel in backWheels) place(wheel, 0f, 0f, 0f, backSpin, 0f)
    }

    /** The driver's head holds the kart up, until the driver is out. */
    private fun roofHeight(kart: Kart): Float {
        val gone = when (kart.outStage) {
            OutStage.FLYING -> 0f
            OutStage.CLIMBING -> smooth(kart.outProgress / 0.4f)
            else -> 1f
        }
        return ON_HEAD + (ON_ROOF - ON_HEAD) * gone
    }

    /** One and a half turns in the air, then upside down until the driver flips the kart back. */
    private fun rollOf(kart: Kart): Float = when (kart.outStage) {
        OutStage.FLYING -> minOf(1f, kart.outProgress * 1.05f) * 3f * HALF_TURN * -kart.outSide
        OutStage.CLIMBING -> HALF_TURN
        OutStage.FLIPPING -> {
            // Rocks it once, then over it goes, a little too far, and back.
            val t = kart.outProgress
            HALF_TURN * (1f + smooth((t - 0.25f) / 0.6f)) - 0.25f * sin(t * 9f) * (1f - t)
        }
        else -> 0f
    }

    /** The driver outside the kart. Places are in the kart's own space: x is its left side, z its front. */
    private fun moveDriverOnFoot(kart: Kart) {
        val t = kart.outProgress.coerceIn(0f, 1f)
        val step = sin(clock * 24f)
        val m = when (kart.outStage) {
            OutStage.CLIMBING -> {
                // Pops out from under the kart and shakes its head.
                val out = smooth(t * 1.6f)
                matrix.set(out * BESIDE, STANDING - (1f - out) * 0.9f + sin(out * HALF_TURN) * 0.9f, 0f, yaw = -QUARTER + sin(t * 25f) * 0.5f, roll = (1f - out) * 2f)
            }
            OutStage.FLIPPING -> {
                val heave = sin(minOf(1f, t * 1.4f) * HALF_TURN)
                matrix.set(BESIDE - heave * 0.1f, STANDING + heave * 0.35f, 0f, yaw = -QUARTER, pitch = heave * 0.5f)
            }
            OutStage.DRAGGING -> {
                // Walks from the side to the front, then pulls backwards, leaning away from the kart.
                val walk = smooth(t * 4f)
                val pull = 0.25f + 0.3f * abs(sin(t * 2f * HALF_TURN))
                matrix.set(
                    BESIDE * (1f - smooth(walk * 2f - 1f)), STANDING + abs(step) * 0.14f, IN_FRONT * smooth(walk * 2f),
                    yaw = -QUARTER - QUARTER * walk, pitch = -pull * walk, roll = step * 0.16f,
                )
            }
            else -> {
                // A proud leap back into the seat.
                val x = smooth(t)
                matrix.set(
                    driver.x, STANDING + (driver.y - STANDING) * x + sin(t * HALF_TURN) * 2.2f, IN_FRONT + (driver.z - IN_FRONT) * x,
                    yaw = -HALF_TURN * (1f - x), pitch = t * 2f * HALF_TURN,
                )
            }
        }
        transforms.setTransform(transforms.getInstance(driver.entity), m)
    }

    private fun updateEyes(kart: Kart, jiggle: Float, nose: Float, lean: Float, seconds: Float) {
        val wantedSize = if (kart.face == Face.SHOCKED || kart.outStage == OutStage.FLYING) 1.45f else 1f
        val blink = (clock + number * 0.9f) % 3.4f < 0.11f
        val wantedOpen = when {
            kart.face == Face.SMUG -> 0.55f
            kart.face == Face.HAPPY && blink -> 0.1f
            else -> 1f
        }
        eyeSize = ease(eyeSize, wantedSize, 18f, seconds)
        eyeOpen = ease(eyeOpen, wantedOpen, 30f, seconds)
        val dizzy = kart.face == Face.DIZZY
        setFlipped(
            eyes,
            matrix.set(
                eyes.x, eyes.y + jiggle + abs(nose), eyes.z,
                yaw = -kart.steer * 0.12f,
                pitch = nose,
                roll = lean + if (dizzy) sin(clock * 14f) * 0.35f else 0f,
                scaleX = eyeSize, scaleY = eyeSize * eyeOpen, scaleZ = eyeSize,
            ),
        )
    }

    private fun place(part: Part, dx: Float, dy: Float, yaw: Float, pitch: Float, roll: Float) {
        setFlipped(part, matrix.set(part.x + dx, part.y + dy, part.z, yaw, pitch, roll))
    }

    /** Parts of the kart roll over together, while a driver on foot stays upright. */
    private fun setFlipped(part: Part, local: FloatArray) {
        multiply(flip.values, local, product)
        transforms.setTransform(transforms.getInstance(part.entity), product)
    }

    private fun turn(angle: Float, by: Float): Float = (angle + by) % (2f * HALF_TURN)

    private companion object {
        const val FRONT_RADIUS = 0.42f
        const val BACK_RADIUS = 0.52f
        const val HALF_TURN = PI.toFloat()
        const val QUARTER = HALF_TURN / 2
        const val ON_HEAD = 2.65f
        const val ON_ROOF = 1.5f
        const val STANDING = 0.36f
        const val BESIDE = 2.4f
        const val IN_FRONT = 3f

        fun smooth(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * (3f - 2f * x)
        }
    }
}

/** Moves smoothly towards a target, the same at any frame rate. */
internal fun ease(from: Float, to: Float, speed: Float, seconds: Float): Float =
    from + (to - from) * (1f - exp(-speed * seconds))
