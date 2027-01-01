package com.racinggame.app.render

import kotlin.math.cos
import kotlin.math.sin

/** Reused 4x4 matrices, so moving things creates no garbage. */
internal class Transform {
    val values = FloatArray(16).also { it[15] = 1f }

    /** Scale first, then roll (z), pitch (x), yaw (y), then move. */
    fun set(
        x: Float, y: Float, z: Float,
        yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f,
        scaleX: Float = 1f, scaleY: Float = scaleX, scaleZ: Float = scaleX,
    ): FloatArray {
        val sy = sin(yaw); val cy = cos(yaw)
        val sx = sin(pitch); val cx = cos(pitch)
        val sz = sin(roll); val cz = cos(roll)
        values[0] = (cy * cz + sy * sx * sz) * scaleX
        values[1] = cx * sz * scaleX
        values[2] = (-sy * cz + cy * sx * sz) * scaleX
        values[4] = (-cy * sz + sy * sx * cz) * scaleY
        values[5] = cx * cz * scaleY
        values[6] = (sy * sz + cy * sx * cz) * scaleY
        values[8] = sy * cx * scaleZ
        values[9] = -sx * scaleZ
        values[10] = cy * cx * scaleZ
        values[12] = x
        values[13] = y
        values[14] = z
        return values
    }
}

/** out = a * b: does [b] first, then [a]. */
internal fun multiply(a: FloatArray, b: FloatArray, out: FloatArray) {
    for (column in 0..3) for (row in 0..3) {
        var sum = 0f
        for (k in 0..3) sum += a[k * 4 + row] * b[column * 4 + k]
        out[column * 4 + row] = sum
    }
}
