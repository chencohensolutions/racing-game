package racing.core

import kotlin.math.sqrt

/**
 * The road, kerbs, start line and grass as triangles, ready for any phone's 3D library.
 * Both views build the road from the same track the race uses, so what you see is what you drive on.
 */
class TrackGeometry(track: Track, groundSize: Float = 420f) {
    /** x, y, z for each corner. */
    val positions: FloatArray

    /** Normal as x, y, z for each corner. */
    val normals: FloatArray

    /** Linear red, green, blue, alpha for each corner. */
    val colours: FloatArray
    val indices: IntArray

    private val p = FloatList()
    private val n = FloatList()
    private val c = FloatList()
    private val ix = mutableListOf<Int>()

    init {
        ground(groundSize)
        strip(track, -track.halfWidth, track.halfWidth, ROAD_Y, ROAD_Y, ROAD) { true }
        strip(track, -0.14f, 0.14f, LINE_Y, LINE_Y, WHITE) { it % 4 < 2 }
        for (side in intArrayOf(-1, 1)) kerb(track, side)
        startLine(track)
        positions = p.toArray()
        normals = n.toArray()
        colours = c.toArray()
        indices = ix.toIntArray()
    }

    private fun ground(size: Float) {
        // A grid, not one huge square, so lighting stays precise everywhere.
        val cells = 24
        val cell = size * 2 / cells
        for (i in 0 until cells) for (j in 0 until cells) {
            val x = -58f - size + i * cell
            val z = 22f - size + j * cell
            val colour = if ((i + j) % 2 == 0) GRASS else GRASS_LIGHT
            quad(x + cell, 0f, z, x, 0f, z, x + cell, 0f, z + cell, x, 0f, z + cell, colour)
        }
    }

    /** A band along the track, from offset [a] to offset [b]. */
    private fun strip(track: Track, a: Float, b: Float, ya: Float, yb: Float, colour: FloatArray, show: (Int) -> Boolean) {
        for (i in 0 until track.count) {
            if (!show(i)) continue
            val j = track.wrap(i + 1)
            quad(
                track.x[i] + track.dirZ[i] * b, yb, track.z[i] - track.dirX[i] * b,
                track.x[i] + track.dirZ[i] * a, ya, track.z[i] - track.dirX[i] * a,
                track.x[j] + track.dirZ[j] * b, yb, track.z[j] - track.dirX[j] * b,
                track.x[j] + track.dirZ[j] * a, ya, track.z[j] - track.dirX[j] * a,
                colour,
            )
        }
    }

    private fun kerb(track: Track, side: Int) {
        val inner = track.halfWidth * side
        val top1 = (track.halfWidth + 0.18f) * side
        val top2 = (track.halfWidth + 0.75f) * side
        val outer = (track.halfWidth + 0.95f) * side
        for ((first, colour) in listOf(true to KERB_RED, false to WHITE)) {
            val show = { i: Int -> (i / 2 % 2 == 0) == first }
            if (side > 0) {
                strip(track, inner, top1, ROAD_Y, KERB_Y, colour, show)
                strip(track, top1, top2, KERB_Y, KERB_Y, colour, show)
                strip(track, top2, outer, KERB_Y, 0f, colour, show)
            } else {
                strip(track, outer, top2, 0f, KERB_Y, colour, show)
                strip(track, top2, top1, KERB_Y, KERB_Y, colour, show)
                strip(track, top1, inner, KERB_Y, ROAD_Y, colour, show)
            }
        }
    }

    private fun startLine(track: Track) {
        val squares = 10
        val size = track.halfWidth * 2 / squares
        for (row in 0..1) for (k in 0 until squares) {
            val a = -track.halfWidth + k * size
            val from = row * 1.1f
            val to = from + 1.1f
            val colour = if ((row + k) % 2 == 0) WHITE else DARK
            fun x(offset: Float, along: Float) = track.x[0] + track.dirZ[0] * offset + track.dirX[0] * along
            fun z(offset: Float, along: Float) = track.z[0] - track.dirX[0] * offset + track.dirZ[0] * along
            quad(
                x(a + size, from), START_Y, z(a + size, from), x(a, from), START_Y, z(a, from),
                x(a + size, to), START_Y, z(a + size, to), x(a, to), START_Y, z(a, to), colour,
            )
        }
    }

    /** Corners in the order near left, near right, far left, far right, seen from above. */
    private fun quad(
        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float, colour: FloatArray,
    ) {
        val ux = cx - bx; val uy = cy - by; val uz = cz - bz
        val vx = ax - dx; val vy = ay - dy; val vz = az - dz
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val flip = if (ny < 0f) -1f else 1f
        val size = flip * sqrt(nx * nx + ny * ny + nz * nz)
        nx /= size; ny /= size; nz /= size
        val first = p.size / 3
        p.add(ax, ay, az); p.add(bx, by, bz); p.add(cx, cy, cz); p.add(dx, dy, dz)
        repeat(4) {
            n.add(nx, ny, nz)
            c.add(colour[0], colour[1], colour[2])
            c.add(1f)
        }
        // Counter-clockwise from above, so the top side is the visible one.
        ix += listOf(first, first + 1, first + 2, first + 1, first + 3, first + 2)
    }

    private class FloatList {
        private var data = FloatArray(4096)
        var size = 0; private set

        fun add(vararg values: Float) {
            if (size + values.size > data.size) data = data.copyOf(data.size * 2)
            for (v in values) data[size++] = v
        }

        fun toArray() = data.copyOf(size)
    }

    private companion object {
        const val ROAD_Y = 0.03f
        const val LINE_Y = 0.05f
        const val START_Y = 0.06f
        const val KERB_Y = 0.16f
        val GRASS = floatArrayOf(0.16f, 0.55f, 0.05f)
        val GRASS_LIGHT = floatArrayOf(0.19f, 0.6f, 0.06f)
        val ROAD = floatArrayOf(0.12f, 0.115f, 0.17f)
        val WHITE = floatArrayOf(0.9f, 0.9f, 0.88f)
        val DARK = floatArrayOf(0.02f, 0.02f, 0.03f)
        val KERB_RED = floatArrayOf(0.85f, 0.03f, 0.03f)
    }
}
