package com.racinggame.app.render

import com.google.android.filament.TransformManager
import racing.core.Track

/**
 * Puts things on the real road. All movement is worked out on the flat plan of the track, and this bends it
 * over hills and around loops as the very last step.
 */
internal class Ground(private val transforms: TransformManager, val track: Track) {
    private val frame = FloatArray(16)
    private val flat = FloatArray(16)
    private val product = FloatArray(16)

    /** [onPlan] is a matrix on the flat plan, close to sample [sample] of the track. */
    fun place(entity: Int, onPlan: FloatArray, sample: Int) {
        track.toWorld(onPlan[12], onPlan[13], onPlan[14], sample, frame)
        onPlan.copyInto(flat)
        flat[12] = 0f
        flat[13] = 0f
        flat[14] = 0f
        multiply(frame, flat, product)
        transforms.setTransform(transforms.getInstance(entity), product)
    }

    /** Below everything, and tiny. */
    fun hide(entity: Int) {
        flat.fill(0f)
        flat[0] = 0.02f
        flat[5] = 0.02f
        flat[10] = 0.02f
        flat[13] = -500f
        flat[15] = 1f
        transforms.setTransform(transforms.getInstance(entity), flat)
    }
}
