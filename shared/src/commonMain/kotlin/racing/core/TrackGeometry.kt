package racing.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The road, kerbs, start line and grass as triangles, ready for any phone's 3D library.
 * No two surfaces share a place or lie close together, because that flickers on phones.
 * Both views build the road from the same track the race uses, so what you see is what you drive on.
 */
class TrackGeometry(track: Track, groundSize: Float = 560f) {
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

    private val smoothBend = FloatArray(track.count) { i ->
        // The sharpest bend close by, so the edge changes smoothly along the road.
        var bend = 0f
        for (k in -4..4) track.curvature(track.wrap(i + k)).let { if (abs(it) > abs(bend)) bend = it }
        bend
    }

    init {
        ground(groundSize)
        road(track)
        for (side in intArrayOf(-1, 1)) {
            kerb(track, side)
            grass(track, side)
        }
        positions = p.toArray()
        normals = n.toArray()
        colours = c.toArray()
        indices = ix.toIntArray()
    }

    private fun ground(size: Float) {
        // A grid, not one huge square, so lighting stays precise everywhere.
        val cells = 32
        val cell = size * 2 / cells
        for (i in 0 until cells) for (j in 0 until cells) {
            val x = Tracks.MIDDLE_X - size + i * cell
            val z = Tracks.MIDDLE_Z - size + j * cell
            val colour = if ((i + j) % 2 == 0) GRASS else GRASS_LIGHT
            quad(x + cell, FIELD_Y, z, x, FIELD_Y, z, x + cell, FIELD_Y, z + cell, x, FIELD_Y, z + cell, colour)
        }
    }

    /** The road surface, cut into pieces so the centre line and start line are part of it. */
    private fun road(track: Track) {
        val half = track.halfWidth
        val open = { i: Int -> i >= START_ROWS }
        strip(track, -half, -LINE, ROAD_Y, ROAD_Y, ROAD, open)
        strip(track, LINE, half, ROAD_Y, ROAD_Y, ROAD, open)
        strip(track, -LINE, LINE, ROAD_Y, ROAD_Y, WHITE) { it >= START_ROWS && it % 4 < 2 }
        strip(track, -LINE, LINE, ROAD_Y, ROAD_Y, ROAD) { it >= START_ROWS && it % 4 >= 2 }
        val squares = 10
        val size = half * 2 / squares
        for (row in 0 until START_ROWS) for (k in 0 until squares) {
            val from = -half + k * size
            strip(track, from, from + size, ROAD_Y, ROAD_Y, if ((row + k) % 2 == 0) WHITE else DARK) { it == row }
        }
    }

    /** Level grass beside the road, then a slope down to the field. */
    private fun grass(track: Track, side: Int) {
        val edge = track.halfWidth + Track.KERB_WIDTH
        val flat = track.halfWidth + FLAT_GRASS
        val low = track.halfWidth + SLOPE_END
        if (side > 0) {
            strip(track, edge, flat, 0f, 0f, GRASS_LIGHT) { true }
            strip(track, flat, low, 0f, SLOPE_Y, GRASS_LIGHT) { true }
        } else {
            strip(track, -flat, -edge, 0f, 0f, GRASS_LIGHT) { true }
            strip(track, -low, -flat, SLOPE_Y, 0f, GRASS_LIGHT) { true }
        }
    }

    /** A band along the track, from offset [a] to offset [b]. */
    private fun strip(track: Track, a: Float, b: Float, ya: Float, yb: Float, colour: FloatArray, show: (Int) -> Boolean) {
        for (i in 0 until track.count) {
            if (!show(i)) continue
            val j = track.wrap(i + 1)
            val ai = track.reach(i, a); val bi = track.reach(i, b)
            val aj = track.reach(j, a); val bj = track.reach(j, b)
            // In the middle of a tight turn there is no room left for this band.
            if (bi - ai < 0.01f || bj - aj < 0.01f) continue
            quad(
                track.x[i] + track.dirZ[i] * bi, yb, track.z[i] - track.dirX[i] * bi,
                track.x[i] + track.dirZ[i] * ai, ya, track.z[i] - track.dirX[i] * ai,
                track.x[j] + track.dirZ[j] * bj, yb, track.z[j] - track.dirX[j] * bj,
                track.x[j] + track.dirZ[j] * aj, ya, track.z[j] - track.dirX[j] * aj,
                colour,
            )
        }
    }

    /** The offset, cut off before the centre of a tight turn, where the band would fold over itself. */
    private fun Track.reach(i: Int, offset: Float): Float {
        val bend = smoothBend[i]
        if (offset * bend <= 0f) return offset
        val limit = 0.85f / abs(bend)
        return offset.coerceIn(-limit, limit)
    }

    private fun kerb(track: Track, side: Int) {
        val inner = track.halfWidth * side
        val top1 = (track.halfWidth + 0.18f) * side
        val top2 = (track.halfWidth + 0.75f) * side
        val outer = (track.halfWidth + Track.KERB_WIDTH) * side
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

    companion object {
        /** The wide field lies lower than everything near the road. */
        const val FIELD_Y = -1f

        /** Height of the grass this far from the edge of the road. */
        fun groundHeight(fromEdge: Float): Float =
            if (fromEdge <= FLAT_GRASS) 0f else maxOf(FIELD_Y, (fromEdge - FLAT_GRASS) / (SLOPE_END - FLAT_GRASS) * SLOPE_Y)

        private const val ROAD_Y = Track.ROAD_HEIGHT
        private const val KERB_Y = Track.KERB_HEIGHT
        private const val LINE = 0.16f
        private const val START_ROWS = 2
        private const val FLAT_GRASS = 11f
        private const val SLOPE_END = 15f

        /** A little below the field, so the slope cuts through it cleanly. */
        private const val SLOPE_Y = -1.6f
        private val GRASS = floatArrayOf(0.16f, 0.55f, 0.05f)
        private val GRASS_LIGHT = floatArrayOf(0.19f, 0.6f, 0.06f)
        private val ROAD = floatArrayOf(0.12f, 0.115f, 0.17f)
        private val WHITE = floatArrayOf(0.9f, 0.9f, 0.88f)
        private val DARK = floatArrayOf(0.02f, 0.02f, 0.03f)
        private val KERB_RED = floatArrayOf(0.85f, 0.03f, 0.03f)
    }
}
