package racing.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The road, kerbs, start line and grass as triangles, ready for any phone's 3D library.
 * No two surfaces share a place or lie close together, because that flickers on phones.
 * Both views build the road from the same track the race uses, so what you see is what you drive on.
 */
class TrackGeometry(track: Track, groundSize: Float = 560f, private val city: City? = null) {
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

    private val shape = track.shape
    private val corners = FloatArray(12)

    init {
        ground(track, groundSize)
        road(track)
        for (side in intArrayOf(-1, 1)) {
            kerb(track, side)
            grass(track, side)
            rail(track, side)
        }
        underside(track)
        city?.let {
            sideStreets(it)
            water(it)
        }
        positions = p.toArray()
        normals = n.toArray()
        colours = c.toArray()
        indices = ix.toIntArray()
    }

    private fun ground(track: Track, size: Float) {
        // A grid, not one huge square, so lighting stays precise everywhere.
        val cells = 32
        val y = if (city == null) FIELD_Y else CITY_FIELD_Y
        val cell = size * 2 / cells
        for (i in 0 until cells) for (j in 0 until cells) {
            val x = track.middleX - size + i * cell
            val z = track.middleZ - size + j * cell
            val colour = if ((i + j) % 2 == 0) GRASS else GRASS_LIGHT
            floatArrayOf(x + cell, y, z, x, y, z, x + cell, y, z + cell, x, y, z + cell).copyInto(corners)
            quad(colour)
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
        val open = { i: Int -> !shape.looping[i] || !shape.looping[track.wrap(i + 1)] }
        val flatEdge = Edge { flat * side to 0f }
        // Under a hill the slope is longer, and it always ends in the field.
        val lowEdge = Edge { i -> (flat + slopeWidth(shape.y[i])) * side to SLOPE_Y - shape.y[i] }
        val near = if (city == null) GRASS_LIGHT else PAVEMENT
        if (side > 0) {
            strip(track, edge, flat, 0f, 0f, near, open)
            strip(track, flatEdge, lowEdge, GRASS_LIGHT, open)
        } else {
            strip(track, -flat, -edge, 0f, 0f, near, open)
            strip(track, lowEdge, flatEdge, GRASS_LIGHT, open)
        }
    }

    /** Flat pieces with a round end on both sides, so bends and crossings have no gaps. */
    private fun sideStreets(city: City) {
        for (s in city.sideStreets) {
            val length = sqrt((s.x2 - s.x1) * (s.x2 - s.x1) + (s.z2 - s.z1) * (s.z2 - s.z1))
            if (length < 0.1f) continue
            val dx = (s.x2 - s.x1) / length
            val dz = (s.z2 - s.z1) / length
            val w = s.halfWidth
            // From the start to the end: how far back and how wide.
            val cuts = listOf(-0.7f to 0.7f, 0f to 1f)
            fun row(at: Int, x: Float, z: Float, wide: Float) {
                corners[at] = x + dz * wide; corners[at + 1] = SIDE_Y; corners[at + 2] = z - dx * wide
                corners[at + 3] = x - dz * wide; corners[at + 4] = SIDE_Y; corners[at + 5] = z + dx * wide
            }
            val rows = cuts.map { (back, wide) -> Triple(s.x1 + dx * back * w, s.z1 + dz * back * w, wide * w) } +
                cuts.reversed().map { (back, wide) -> Triple(s.x2 - dx * back * w, s.z2 - dz * back * w, wide * w) }
            for (k in 1 until rows.size) {
                row(0, rows[k - 1].first, rows[k - 1].second, rows[k - 1].third)
                row(6, rows[k].first, rows[k].second, rows[k].third)
                quad(SIDE_ROAD)
            }
        }
    }

    private fun water(city: City) {
        for (shape in city.water) {
            val t = triangles(shape)
            val first = p.size / 3
            for (i in 0 until shape.size / 2) {
                p.add(shape[i * 2], WATER_Y, shape[i * 2 + 1])
                n.add(0f, 1f, 0f)
                c.add(WATER[0], WATER[1], WATER[2], 1f)
            }
            for (k in t.indices step 3) {
                val a = t[k]; val b = t[k + 1]; val e = t[k + 2]
                val turn = (shape[b * 2 + 1] - shape[a * 2 + 1]) * (shape[e * 2] - shape[a * 2]) - (shape[b * 2] - shape[a * 2]) * (shape[e * 2 + 1] - shape[a * 2 + 1])
                ix += if (turn > 0f) listOf(first + a, first + b, first + e) else listOf(first + a, first + e, first + b)
            }
        }
    }

    /** Low walls that lead into a loop and go all the way round. */
    private fun rail(track: Track, side: Int) {
        val profile = listOf(0f to 0f, 0.06f to 1f, 0.16f to 1.1f, 0.4f to 1.1f, 0.5f to 1f, 0.56f to UNDER_Y)
        for (k in 0 until profile.size - 1) {
            val near = Edge { i -> (track.limit(i) + RAIL_GAP + profile[k].first) * side to profile[k].second }
            val far = Edge { i -> (track.limit(i) + RAIL_GAP + profile[k + 1].first) * side to profile[k + 1].second }
            for ((first, colour) in listOf(true to RAIL, false to WHITE)) {
                val show = { i: Int -> !track.isOpen(i) && (i / 2 % 2 == 0) == first }
                if (side > 0) strip(track, near, far, colour, show) else strip(track, far, near, colour, show)
            }
        }
    }

    /** The outside of a loop. */
    private fun underside(track: Track) {
        val half = track.halfWidth + 1f
        val a = Edge { -half to UNDER_Y }
        val b = Edge { half to UNDER_Y }
        for ((first, colour) in listOf(true to RAIL, false to YELLOW)) {
            strip(track, a, b, colour, { shape.looping[it] && (it / 3 % 2 == 0) == first }, below = true)
        }
    }

    /** A band along the track, from offset [a] to offset [b]. */
    private fun strip(track: Track, a: Float, b: Float, ya: Float, yb: Float, colour: FloatArray, show: (Int) -> Boolean) =
        strip(track, { a to ya }, { b to yb }, colour, show)

    /** One side of a band: its offset and its height above the road, for each sample. */
    private fun interface Edge {
        fun at(i: Int): Pair<Float, Float>
    }

    private fun strip(track: Track, from: Edge, to: Edge, colour: FloatArray, show: (Int) -> Boolean, below: Boolean = false) {
        for (i in 0 until track.count) {
            if (!show(i)) continue
            val j = track.wrap(i + 1)
            val (a, ya) = from.at(i); val (b, yb) = to.at(i)
            val (a2, ya2) = from.at(j); val (b2, yb2) = to.at(j)
            val ai = track.reach(i, a); val bi = track.reach(i, b)
            val aj = track.reach(j, a2); val bj = track.reach(j, b2)
            // In the middle of a tight turn there is no room left for this band.
            if (bi - ai < 0.01f || bj - aj < 0.01f) continue
            corner(0, i, bi, yb)
            corner(3, i, ai, ya)
            corner(6, j, bj, yb2)
            corner(9, j, aj, ya2)
            quad(if (colour === ROAD) roadColour(shape.up[i * 3 + 1]) else colour, below)
        }
    }

    private fun corner(at: Int, i: Int, offset: Float, y: Float) {
        // Banks go straight down, not at a right angle to a sloping road.
        val upright = y < UNDER_Y - 0.01f
        val k = i * 3
        corners[at] = shape.x[i] + shape.left[k] * offset + if (upright) 0f else shape.up[k] * y
        corners[at + 1] = shape.y[i] + shape.left[k + 1] * offset + if (upright) y else shape.up[k + 1] * y
        corners[at + 2] = shape.z[i] + shape.left[k + 2] * offset + if (upright) 0f else shape.up[k + 2] * y
    }

    /** The top of a loop faces away from the sun, so its paint is lighter. Otherwise the road looks black there. */
    private fun roadColour(up: Float): FloatArray {
        val turned = (1f - up) / 2
        if (turned < 0.03f) return ROAD
        return FloatArray(3) { ROAD[it] + (ROAD_TOP[it] - ROAD[it]) * turned }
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

    /** Uses [corners], in the order near left, near right, far left, far right, seen from above. */
    private fun quad(colour: FloatArray, below: Boolean = false) {
        val q = corners
        val ux = q[6] - q[3]; val uy = q[7] - q[4]; val uz = q[8] - q[5]
        val vx = q[0] - q[9]; val vy = q[1] - q[10]; val vz = q[2] - q[11]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val size = sqrt(nx * nx + ny * ny + nz * nz) * if (below) -1f else 1f
        nx /= size; ny /= size; nz /= size
        val first = p.size / 3
        for (value in q) p.add(value)
        repeat(4) {
            n.add(nx, ny, nz)
            c.add(colour[0], colour[1], colour[2])
            c.add(1f)
        }
        // Counter-clockwise from above, so the top side is the visible one.
        ix += if (below) listOf(first, first + 2, first + 1, first + 1, first + 2, first + 3)
        else listOf(first, first + 1, first + 2, first + 1, first + 3, first + 2)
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

        /** In a city everything is level. */
        const val CITY_FIELD_Y = -0.15f

        /** Height of the ground beside a road that is [road] high, this far from the edge of the road. */
        fun groundHeight(fromEdge: Float, road: Float = 0f): Float =
            if (fromEdge <= FLAT_GRASS) road
            else maxOf(FIELD_Y, road + (fromEdge - FLAT_GRASS) / slopeWidth(road) * (SLOPE_Y - road))

        private fun slopeWidth(road: Float) = 4f + road * 1.8f

        private const val ROAD_Y = Track.ROAD_HEIGHT
        private const val KERB_Y = Track.KERB_HEIGHT
        private const val LINE = 0.16f
        private const val START_ROWS = 2
        private const val FLAT_GRASS = 11f
        private const val UNDER_Y = -0.5f
        private const val RAIL_GAP = 1.15f

        /** A little below the field, so the slope cuts through it cleanly. */
        private const val SLOPE_Y = -1.6f

        /** Above the pavement and below the road. */
        private const val SIDE_Y = 0.05f
        private const val WATER_Y = 0.02f
        private val PAVEMENT = floatArrayOf(0.72f, 0.58f, 0.42f)
        private val SIDE_ROAD = floatArrayOf(0.2f, 0.19f, 0.25f)
        private val WATER = floatArrayOf(0.05f, 0.4f, 0.75f)
        private val GRASS = floatArrayOf(0.16f, 0.55f, 0.05f)
        private val GRASS_LIGHT = floatArrayOf(0.19f, 0.6f, 0.06f)
        private val ROAD = floatArrayOf(0.12f, 0.115f, 0.17f)
        private val ROAD_TOP = floatArrayOf(0.42f, 0.31f, 0.5f)
        private val WHITE = floatArrayOf(0.9f, 0.9f, 0.88f)
        private val DARK = floatArrayOf(0.02f, 0.02f, 0.03f)
        private val RAIL = floatArrayOf(0.02f, 0.3f, 0.85f)
        private val YELLOW = floatArrayOf(1f, 0.6f, 0.02f)
        private val KERB_RED = floatArrayOf(0.85f, 0.03f, 0.03f)
    }
}
