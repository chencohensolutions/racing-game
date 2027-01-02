package racing.core

import kotlin.math.sqrt

// Small helpers for flat shapes: lists of x and z, one pair for each corner.

/** Positive when the corners go from +z towards +x, and negative the other way round. */
internal fun areaOf(shape: FloatArray): Float {
    var sum = 0f
    val n = shape.size / 2
    for (i in 0 until n) {
        val j = (i + 1) % n
        sum += shape[j * 2] * shape[i * 2 + 1] - shape[i * 2] * shape[j * 2 + 1]
    }
    return sum / 2
}

internal fun isInside(shape: FloatArray, px: Float, pz: Float): Boolean {
    var inside = false
    val n = shape.size / 2
    var j = n - 1
    for (i in 0 until n) {
        val xi = shape[i * 2]; val zi = shape[i * 2 + 1]
        val xj = shape[j * 2]; val zj = shape[j * 2 + 1]
        if ((zi > pz) != (zj > pz) && px < (xj - xi) * (pz - zi) / (zj - zi) + xi) inside = !inside
        j = i
    }
    return inside
}

internal fun distanceToLine(px: Float, pz: Float, ax: Float, az: Float, bx: Float, bz: Float): Float {
    val dx = bx - ax
    val dz = bz - az
    val size = dx * dx + dz * dz
    val t = if (size == 0f) 0f else (((px - ax) * dx + (pz - az) * dz) / size).coerceIn(0f, 1f)
    val ex = px - ax - dx * t
    val ez = pz - az - dz * t
    return sqrt(ex * ex + ez * ez)
}

/** Distance from a point to a shape, 0 inside it. */
internal fun distanceTo(shape: FloatArray, px: Float, pz: Float): Float {
    if (isInside(shape, px, pz)) return 0f
    var best = Float.MAX_VALUE
    val n = shape.size / 2
    for (i in 0 until n) {
        val j = (i + 1) % n
        best = minOf(best, distanceToLine(px, pz, shape[i * 2], shape[i * 2 + 1], shape[j * 2], shape[j * 2 + 1]))
    }
    return best
}

/** Cuts a shape without holes into triangles by clipping ears. Gives corner numbers, three for each triangle. */
internal fun triangles(shape: FloatArray): IntArray {
    val left = (0 until shape.size / 2).toMutableList()
    val turn = if (areaOf(shape) < 0f) -1f else 1f
    val out = mutableListOf<Int>()
    fun cross(a: Int, b: Int, c: Int): Float =
        turn * ((shape[c * 2] - shape[a * 2]) * (shape[b * 2 + 1] - shape[a * 2 + 1]) - (shape[b * 2] - shape[a * 2]) * (shape[c * 2 + 1] - shape[a * 2 + 1]))
    while (left.size > 3) {
        val n = left.size
        val ear = left.indices.firstOrNull { i ->
            val a = left[(i + n - 1) % n]; val b = left[i]; val c = left[(i + 1) % n]
            cross(a, b, c) > 1e-5f && left.none { p -> p != a && p != b && p != c && cross(a, b, p) >= 0f && cross(b, c, p) >= 0f && cross(c, a, p) >= 0f }
        } ?: left.indices.firstOrNull { i -> kotlin.math.abs(cross(left[(i + n - 1) % n], left[i], left[(i + 1) % n])) <= 1e-5f }
            // A broken outline that crosses itself. What is done so far is good enough.
            ?: return out.toIntArray()
        out += left[(ear + n - 1) % n]
        out += left[ear]
        out += left[(ear + 1) % n]
        left.removeAt(ear)
    }
    out += left
    return out.toIntArray()
}

/** Finds which things are near a place without looking at all of them. */
internal class Nearby(private val cell: Float) {
    private val cells = HashMap<Long, MutableList<Int>>()

    private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
    private fun cellOf(v: Float) = kotlin.math.floor(v / cell).toInt()

    fun add(thing: Int, x1: Float, z1: Float, x2: Float = x1, z2: Float = z1) {
        for (i in cellOf(minOf(x1, x2))..cellOf(maxOf(x1, x2))) for (j in cellOf(minOf(z1, z2))..cellOf(maxOf(z1, z2)))
            cells.getOrPut(key(i, j)) { mutableListOf() } += thing
    }

    /** Calls [see] for everything that could be within [reach], sometimes more than once. */
    fun each(x1: Float, z1: Float, x2: Float, z2: Float, reach: Float, see: (Int) -> Unit) {
        for (i in cellOf(minOf(x1, x2) - reach)..cellOf(maxOf(x1, x2) + reach)) for (j in cellOf(minOf(z1, z2) - reach)..cellOf(maxOf(z1, z2) + reach))
            cells[key(i, j)]?.forEach(see)
    }

    fun each(x: Float, z: Float, reach: Float, see: (Int) -> Unit) = each(x, z, x, z, reach, see)
}
