package racing.core

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Triangles of some buildings that stand close together, so a phone can skip the ones behind the camera. */
class CityBlock(
    /** x, y, z for each corner. */
    val positions: FloatArray,
    /** Normal as x, y, z for each corner. */
    val normals: FloatArray,
    /** Linear red, green, blue for each corner. */
    val colours: FloatArray,
    /** For each corner: windows along the wall, and floors up. Each whole number is one window. Below 0 where there are none, such as on roofs. */
    val windows: FloatArray,
    val indices: IntArray,
)

/** Walls and roofs. The view paints the windows, because drawing each one as triangles would be too much for a phone. */
class CityGeometry(city: City) {
    val blocks: List<CityBlock>

    init {
        val builders = HashMap<Pair<Int, Int>, BlockBuilder>()
        fun at(x: Float, z: Float) = builders.getOrPut(floor(x / BLOCK).toInt() to floor(z / BLOCK).toInt()) { BlockBuilder() }
        for (b in city.buildings) at(b.outline[0], b.outline[1]).building(b)
        for (front in city.fronts) Landmarks(at(front.building.outline[0], front.building.outline[1])).add(front)
        blocks = builders.values.map { it.build() }
    }

    private companion object {
        const val BLOCK = 130f
    }
}

internal class BlockBuilder {
    private val p = FloatList()
    private val n = FloatList()
    private val c = FloatList()
    private val w = FloatList()
    private val ix = IntList()

    fun build() = CityBlock(p.toArray(), n.toArray(), c.toArray(), w.toArray(), ix.toArray())

    fun corner(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, colour: FloatArray, u: Float = NO_WINDOWS, v: Float = NO_WINDOWS): Int {
        p.add(x, y, z)
        n.add(nx, ny, nz)
        c.add(colour[0], colour[1], colour[2])
        w.add(u); w.add(v)
        return p.size / 3 - 1
    }

    /** A triangle that is visible from the side its first corner faces. Without any size it is left out. */
    fun triangle(a: Int, b: Int, e: Int) {
        fun side(k: Int, from: Int, axis: Int) = p[k * 3 + axis] - p[from * 3 + axis]
        val ux = side(b, a, 0); val uy = side(b, a, 1); val uz = side(b, a, 2)
        val vx = side(e, a, 0); val vy = side(e, a, 1); val vz = side(e, a, 2)
        val facing = (uy * vz - uz * vy) * n[a * 3] + (uz * vx - ux * vz) * n[a * 3 + 1] + (ux * vy - uy * vx) * n[a * 3 + 2]
        if (facing > 1e-7f) ix.add(a, b, e) else if (facing < -1e-7f) ix.add(a, e, b)
    }

    fun building(b: Building) {
        val s = b.outline
        val count = s.size / 2
        // Outlines are drawn in both directions on the map.
        val out = if (areaOf(s) > 0f) 1f else -1f
        for (i in 0 until count) {
            val j = (i + 1) % count
            val ax = s[i * 2]; val az = s[i * 2 + 1]
            val bx = s[j * 2]; val bz = s[j * 2 + 1]
            val length = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
            if (length < 0.05f) continue
            val nx = -(bz - az) / length * out
            val nz = (bx - ax) / length * out
            // Short walls have no place for a window.
            val from = if (length < 2.4f) NO_WINDOWS else 0f
            val to = if (length < 2.4f) NO_WINDOWS else maxOf(1f, (length / WINDOW_EVERY).roundToInt().toFloat())
            val a = corner(ax, GROUND, az, nx, 0f, nz, b.walls, from, 0f)
            corner(bx, GROUND, bz, nx, 0f, nz, b.walls, to, 0f)
            corner(ax, b.height, az, nx, 0f, nz, b.walls, from, b.floors.toFloat())
            corner(bx, b.height, bz, nx, 0f, nz, b.walls, to, b.floors.toFloat())
            if (out > 0f) {
                ix.add(a, a + 1, a + 2)
                ix.add(a + 1, a + 3, a + 2)
            } else {
                ix.add(a, a + 2, a + 1)
                ix.add(a + 1, a + 2, a + 3)
            }
        }
        if (b.pointed) pointedRoof(b, out) else {
            val first = p.size / 3
            for (i in 0 until count) corner(s[i * 2], b.height, s[i * 2 + 1], 0f, 1f, 0f, b.roof)
            val t = triangles(s)
            for (k in t.indices step 3) upwards(s, first, t[k], t[k + 1], t[k + 2])
        }
    }

    /** Counter-clockwise from above, so the top is the visible side. */
    private fun upwards(s: FloatArray, first: Int, a: Int, b: Int, c: Int) {
        val turn = (s[b * 2 + 1] - s[a * 2 + 1]) * (s[c * 2] - s[a * 2]) - (s[b * 2] - s[a * 2]) * (s[c * 2 + 1] - s[a * 2 + 1])
        if (turn > 0f) ix.add(first + a, first + b, first + c) else ix.add(first + a, first + c, first + b)
    }

    private fun pointedRoof(b: Building, out: Float) {
        val s = b.outline
        val count = s.size / 2
        val mx = (0 until count).sumOf { s[it * 2].toDouble() }.toFloat() / count
        val mz = (0 until count).sumOf { s[it * 2 + 1].toDouble() }.toFloat() / count
        val top = b.height + 4.2f
        for (i in 0 until count) {
            val j = (i + 1) % count
            // A little wider than the walls.
            fun edge(k: Int, axis: Int, middle: Float) = middle + (s[k * 2 + axis] - middle) * 1.07f
            val ax = edge(i, 0, mx); val az = edge(i, 1, mz)
            val bx = edge(j, 0, mx); val bz = edge(j, 1, mz)
            val ux = bx - ax; val uz = bz - az
            val vx = mx - ax; val vy = top - b.height; val vz = mz - az
            var nx = -uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy
            val size = sqrt(nx * nx + ny * ny + nz * nz)
            if (size < 0.01f) continue
            val up = if (ny < 0f) -1f else 1f
            nx *= up / size; ny *= up / size; nz *= up / size
            val a = corner(ax, b.height, az, nx, ny, nz, b.roof)
            corner(bx, b.height, bz, nx, ny, nz, b.roof)
            corner(mx, top, mz, nx, ny, nz, b.roof)
            if (out > 0f) ix.add(a, a + 1, a + 2) else ix.add(a, a + 2, a + 1)
        }
    }

    private companion object {
        const val WINDOW_EVERY = 3.6f
        const val NO_WINDOWS = -1f

        /** A little below the ground. */
        const val GROUND = -0.4f
    }
}
