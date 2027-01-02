package com.racinggame.app.render

import com.google.android.filament.Engine
import com.google.android.filament.gltfio.FilamentAsset
import racing.core.EventType
import racing.core.Kart
import racing.core.KartPose
import racing.core.OutStage
import racing.core.Race
import racing.puppet.KartPuppet
import racing.puppet.KartRig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * One kart on the screen. The model is a single mesh with bones, and the shared [KartPuppet] says where every bone
 * is: springs, tyres, faces, the driver. This class only puts the kart on the road and hands the bones to Filament.
 */
internal class KartView(engine: Engine, private val ground: Ground, model: FilamentAsset, rig: String, number: Int) {
    private val renderables = engine.renderableManager
    private val root = model.root

    // Keep entities, never instances: Filament moves instances around in memory, and an old one points at another object.
    private val skin = model.renderableEntities.first()
    val puppet = KartPuppet(KartRig(rig), number)
    private val bones: FloatBuffer = ByteBuffer.allocateDirect(puppet.matrices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private val matrix = Transform()
    private val flip = Transform()
    private var driftYaw = 0f

    /** For a race with fewer karts. */
    fun hide() = ground.hide(root)

    fun on(event: EventType) = puppet.on(event)

    fun update(race: Race, kart: Kart, pose: KartPose, seconds: Float) {
        driftYaw = ease(driftYaw, -kart.drift * 0.32f, 8f, seconds)
        ground.place(root, matrix.set(pose.x, pose.y, pose.z, yaw = pose.yaw + driftYaw, pitch = pose.pitch, roll = pose.roll), pose.sample)
        val roll = rollOf(kart)
        val upsideDown = (1f - cos(roll)) / 2f
        flip.set(0f, upsideDown * roofHeight(kart) + abs(sin(roll)) * 0.6f, 0f, roll = roll)

        // Everything that rolls over goes with the flip. A driver who has climbed out stays on the ground.
        puppet.update(race, kart, pose, if (kart.isOut) flip.values else null, seconds)
        bones.clear()
        bones.put(puppet.matrices)
        bones.flip()
        renderables.setBonesAsMatrices(renderables.getInstance(skin), bones, puppet.boneCount, 0)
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

    private companion object {
        const val HALF_TURN = PI.toFloat()
        const val ON_HEAD = 2.65f
        const val ON_ROOF = 1.3f

        fun smooth(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * (3f - 2f * x)
        }
    }
}

/** Moves smoothly towards a target, the same at any frame rate. */
internal fun ease(from: Float, to: Float, speed: Float, seconds: Float): Float =
    from + (to - from) * (1f - exp(-speed * seconds))
