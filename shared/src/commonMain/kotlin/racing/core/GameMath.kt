package racing.core

import kotlin.math.PI

internal const val PI_F = PI.toFloat()
internal const val TWO_PI = 2 * PI_F

/** Brings an angle into -PI..PI. */
fun wrapAngle(angle: Float): Float {
    var a = angle % TWO_PI
    if (a > PI_F) a -= TWO_PI
    if (a < -PI_F) a += TWO_PI
    return a
}

internal fun approach(value: Float, target: Float, maxChange: Float): Float =
    if (value < target) minOf(value + maxChange, target) else maxOf(value - maxChange, target)

/** A small repeatable random source, so a race with the same seed plays out the same on every phone. */
class GameRandom(seed: Int) {
    private var state = if (seed == 0) 0x2545F491 else seed

    internal fun sync(s: StateStream) {
        state = s.int(state)
    }

    fun nextBits(): Int {
        state = state xor (state shl 13)
        state = state xor (state ushr 17)
        state = state xor (state shl 5)
        return state
    }

    /** 0 (inclusive) to 1 (exclusive). */
    fun next(): Float = (nextBits() ushr 8) / 16777216f

    fun nextInt(bound: Int): Int = (next() * bound).toInt()
}
