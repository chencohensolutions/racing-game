package com.racinggame.app.render

import com.google.android.filament.TransformManager
import com.google.android.filament.gltfio.FilamentAsset
import racing.core.Face
import racing.core.Kart
import racing.core.KartPose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** One kart on the screen, with all the silly movement that the race logic does not care about. */
internal class KartView(private val transforms: TransformManager, model: FilamentAsset, private val number: Int) {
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
    private var clock = number * 1.7f
    private var frontSpin = 0f
    private var backSpin = 0f
    private var driftYaw = 0f
    private var stretch = 0f
    private var wasHigh = false
    private var landing = 0f
    private var eyeSize = 1f
    private var tumble = 0f
    private var eyeOpen = 1f

    fun update(kart: Kart, pose: KartPose, seconds: Float) {
        clock += seconds
        val speedShare = (kart.speed / 28f).coerceIn(0f, 1.4f)
        driftYaw = ease(driftYaw, -kart.drift * 0.32f, 8f, seconds)
        stretch = ease(stretch, if (kart.boosting) 0.14f else 0f, 10f, seconds)

        // Squash on landing, stretch while boosting.
        if (wasHigh && kart.height <= 0.02f) landing = 1f
        wasHigh = kart.height > 0.15f
        landing = ease(landing, 0f, 7f, seconds)
        val squash = landing * 0.3f * sin(landing * PI.toFloat())
        // A kart that was shoved off the road spins through the air and lands on its roof.
        tumble = if (kart.out > 0f) minOf(tumble + seconds * 10f, 3f * PI.toFloat()) else 0f
        val lift = 0.75f * (1f - cos(tumble))
        transforms.setTransform(
            transforms.getInstance(root),
            matrix.set(
                pose.x, pose.y + lift, pose.z, yaw = pose.yaw + driftYaw, roll = tumble,
                scaleX = 1f + squash - stretch * 0.4f,
                scaleY = 1f - squash - stretch * 0.4f,
                scaleZ = 1f + squash + stretch,
            ),
        )

        // The body leans out of a turn, the driver leans into it, and both jiggle with the engine.
        val rough = if (kart.onGrass) 5f else 1f
        val jiggle = sin(clock * 31f) * 0.012f * rough * (1.2f - speedShare * 0.5f)
        val lean = -kart.steer * 0.1f * speedShare
        val nose = if (kart.boosting) -0.09f else 0f
        place(body, 0f, jiggle, 0f, nose, lean)
        val nod = sin(clock * 9f) * 0.03f * speedShare
        place(driver, -kart.steer * 0.05f, jiggle * 2f, -kart.steer * 0.35f, nod + nose, kart.steer * 0.2f * speedShare)
        updateEyes(kart, jiggle, nose, lean, seconds)

        frontSpin = turn(frontSpin, kart.speed * seconds / FRONT_RADIUS)
        backSpin = turn(backSpin, kart.speed * seconds / BACK_RADIUS * if (kart.boosting) 1.5f else 1f)
        for (wheel in frontWheels) place(wheel, 0f, 0f, -kart.steer * 0.5f, frontSpin, 0f)
        for (wheel in backWheels) place(wheel, 0f, 0f, 0f, backSpin, 0f)
    }

    private fun updateEyes(kart: Kart, jiggle: Float, nose: Float, lean: Float, seconds: Float) {
        val wantedSize = if (kart.face == Face.SHOCKED) 1.45f else 1f
        val blink = (clock + number * 0.9f) % 3.4f < 0.11f
        val wantedOpen = when {
            kart.face == Face.SMUG -> 0.55f
            kart.face == Face.HAPPY && blink -> 0.1f
            else -> 1f
        }
        eyeSize = ease(eyeSize, wantedSize, 18f, seconds)
        eyeOpen = ease(eyeOpen, wantedOpen, 30f, seconds)
        val dizzy = kart.face == Face.DIZZY
        transforms.setTransform(
            transforms.getInstance(eyes.entity),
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
        transforms.setTransform(transforms.getInstance(part.entity), matrix.set(part.x + dx, part.y + dy, part.z, yaw, pitch, roll))
    }

    private fun turn(angle: Float, by: Float): Float = (angle + by) % (2f * PI.toFloat())

    private companion object {
        const val FRONT_RADIUS = 0.42f
        const val BACK_RADIUS = 0.52f
    }
}

/** Moves smoothly towards a target, the same at any frame rate. */
internal fun ease(from: Float, to: Float, speed: Float, seconds: Float): Float =
    from + (to - from) * (1f - exp(-speed * seconds))
