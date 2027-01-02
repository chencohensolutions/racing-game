package com.racinggame.app.render

import com.google.android.filament.Engine
import com.google.android.filament.gltfio.FilamentAsset
import racing.core.EventType
import racing.core.Kart
import racing.core.KartPose
import racing.core.Race
import racing.puppet.KartPuppet
import racing.puppet.KartRig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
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

    /** [flat] is 1 for a kart that an anvil has pressed as flat as a pancake. */
    fun update(race: Race, kart: Kart, pose: KartPose, seconds: Float, flat: Float = 0f) {
        driftYaw = ease(driftYaw, -kart.drift * 0.32f, 8f, seconds)
        val wide = 1f + 0.3f * flat
        ground.place(
            root,
            matrix.set(pose.x, pose.y, pose.z, yaw = pose.yaw + driftYaw, pitch = pose.pitch, roll = if (kart.isOut) 0f else pose.roll, scaleX = wide, scaleY = 1f - 0.62f * flat, scaleZ = wide),
            pose.sample,
        )
        // A kart that tumbles turns around the middle of its weight.
        val roll = if (kart.isOut) pose.roll else 0f
        val up = if (kart.isOut) pose.middle - pose.y - KartPose.WEIGHT_UP * cos(roll) else 0f
        flip.set(KartPose.WEIGHT_UP * sin(roll), up, 0f, roll = roll)

        // Everything that rolls over goes with the flip. A driver who has climbed out stays on the ground.
        puppet.update(race, kart, pose, if (kart.isOut) flip.values else null, seconds)
        bones.clear()
        bones.put(puppet.matrices)
        bones.flip()
        renderables.setBonesAsMatrices(renderables.getInstance(skin), bones, puppet.boneCount, 0)
    }
}

/** Moves smoothly towards a target, the same at any frame rate. */
internal fun ease(from: Float, to: Float, speed: Float, seconds: Float): Float =
    from + (to - from) * (1f - exp(-speed * seconds))
