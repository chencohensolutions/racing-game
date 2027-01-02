package racing.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The ground of a race through real streets: roads with their markings, pavements, parks, water, railways and ramps.
 * All roads have the same height and colour, so they can cross each other freely. Other surfaces have a height of their
 * own, because surfaces close together flicker on phones.
 */
class CityGround private constructor(mesh: Mesh) : Mesh by mesh {
    constructor(track: Track, city: City) : this(Painter(track, city).paint())

    private class Painter(private val track: Track, private val city: City) {
        private val mesh = MeshBuilder()
        private val q = mesh.corners
        private val town = checkNotNull(track.town)
        private val grid = Nearby(20f)

        init {
            for ((i, s) in town.streets.withIndex()) grid.add(i, s.x1, s.z1, s.x2, s.z2)
        }

        fun paint(): Mesh {
            field()
            for (shape in city.greens) mesh.flat(shape, GREEN_Y, GREEN)
            for (shape in city.water) mesh.flat(shape, WATER_Y, WATER)
            for (rail in city.rails) rail(rail)
            lap(track.halfWidth + CityTracks.PAVEMENT, 0f, PAVEMENT)
            lap(track.halfWidth, ROAD_Y, ROAD)
            for ((i, s) in town.streets.withIndex()) {
                val length = lengthOf(s)
                if (length < 0.05f) continue
                // The last ones are the lap itself, which is one smooth band.
                if (i < city.streets.size) {
                    band(s, length, s.halfWidth + CityTracks.PAVEMENT, 0f, PAVEMENT)
                    band(s, length, s.halfWidth, ROAD_Y, ROAD)
                    dashes(i, s, length)
                }
                if (i < city.streets.size) for (side in floatArrayOf(-1f, 1f)) kerb(i, s, length, side)
            }
            for (side in floatArrayOf(-1f, 1f)) lapKerb(side)
            for (zebra in city.zebras) zebra(zebra)
            startLine()
            ramps()
            for (board in city.boards) if (board.post) post(board)
            return mesh.build()
        }

        private fun lengthOf(s: TownStreet) = sqrt((s.x2 - s.x1) * (s.x2 - s.x1) + (s.z2 - s.z1) * (s.z2 - s.z1))

        private fun field() {
            // A grid, not one huge square, so lighting stays precise everywhere.
            val cells = 32
            val cell = SIZE * 2 / cells
            for (i in 0 until cells) for (j in 0 until cells) level(track.middleX - SIZE + (i + 0.5f) * cell, track.middleZ - SIZE + (j + 0.5f) * cell, 0f, 1f, cell, cell, FIELD_Y, FIELD)
        }

        /** A level rectangle around x, z: [long] along the direction, and [wide]. */
        private fun level(x: Float, z: Float, dx: Float, dz: Float, long: Float, wide: Float, y: Float, colour: FloatArray) {
            row(0, x - dx * long / 2, z - dz * long / 2, dx, dz, wide / 2, y)
            row(6, x + dx * long / 2, z + dz * long / 2, dx, dz, wide / 2, y)
            mesh.quad(colour)
        }

        private fun row(at: Int, x: Float, z: Float, dx: Float, dz: Float, half: Float, y: Float) {
            q[at] = x + dz * half; q[at + 1] = y; q[at + 2] = z - dx * half
            q[at + 3] = x - dz * half; q[at + 4] = y; q[at + 5] = z + dx * half
        }

        /** A street with a round end on both sides, so bends and crossings have no gaps. */
        private fun band(s: TownStreet, length: Float, half: Float, y: Float, colour: FloatArray) {
            val dx = (s.x2 - s.x1) / length
            val dz = (s.z2 - s.z1) / length
            fun part(a: Float, wideA: Float, b: Float, wideB: Float) {
                row(0, s.x1 + dx * a, s.z1 + dz * a, dx, dz, half * wideA, y)
                row(6, s.x1 + dx * b, s.z1 + dz * b, dx, dz, half * wideB, y)
                mesh.quad(colour)
            }
            part(-half * 0.92f, 0.38f, -half * 0.7f, 0.7f)
            part(-half * 0.7f, 0.7f, 0f, 1f)
            part(0f, 1f, length, 1f)
            part(length, 1f, length + half * 0.7f, 0.7f)
            part(length + half * 0.7f, 0.7f, length + half * 0.92f, 0.38f)
        }

        private fun lap(half: Float, y: Float, colour: FloatArray) {
            for (i in 0 until track.count) {
                val j = track.wrap(i + 1)
                row(0, track.x[i], track.z[i], track.dirX[i], track.dirZ[i], half, y)
                row(6, track.x[j], track.z[j], track.dirX[j], track.dirZ[j], half, y)
                mesh.quad(colour)
            }
        }

        /** A dashed line in the middle, which stops before crossings. */
        private fun dashes(own: Int, s: TownStreet, length: Float) {
            val dx = (s.x2 - s.x1) / length
            val dz = (s.z2 - s.z1) / length
            val many = (length / 8f).roundToInt()
            for (k in 0 until many) {
                val at = (k + 0.5f) * length / many
                val x = s.x1 + dx * at
                val z = s.z1 + dz * at
                var free = true
                grid.each(x, z, 12f) { i ->
                    val o = town.streets[i]
                    if (i == own || i >= city.streets.size) return@each
                    val size = lengthOf(o)
                    if (size < 0.05f) return@each
                    val same = abs(dx * (o.x2 - o.x1) + dz * (o.z2 - o.z1)) / size > 0.94f
                    val d = distanceToLine(x, z, o.x1, o.z1, o.x2, o.z2)
                    if (d < o.halfWidth + if (same) -2f else 1.5f) {
                        // The next piece of the same street isn't a crossing.
                        if (!same || distanceToLine(x + dx * 40f, z + dz * 40f, o.x1, o.z1, o.x2, o.z2) > 42f && d > 1f) free = false
                    }
                }
                if (free && track.rampAt(x, z, track.nearest(x, z, -1)) == 0f) level(x, z, dx, dz, 3.4f, 0.32f, PAINT_Y, WHITE)
            }
        }

        /** Stones along the edge, where no other street comes in. */
        private fun kerb(own: Int, s: TownStreet, length: Float, side: Float) {
            val dx = (s.x2 - s.x1) / length
            val dz = (s.z2 - s.z1) / length
            val ex = s.x1 + dz * side * s.halfWidth
            val ez = s.z1 - dx * side * s.halfWidth
            val pieces = maxOf(1, length.roundToInt())
            var from = -1
            for (piece in 0..pieces) {
                val open = piece < pieces && run {
                    val at = (piece + 0.5f) / pieces * length
                    var free = true
                    grid.each(ex + dx * at, ez + dz * at, 8f) { i ->
                        if (i == own) return@each
                        val o = town.streets[i]
                        // Where the lap runs along a street, only the lap has kerbs.
                        val margin = if (i >= city.streets.size) 0.25f else -0.2f
                        if (distanceToLine(ex + dx * at, ez + dz * at, o.x1, o.z1, o.x2, o.z2) < o.halfWidth + margin) free = false
                    }
                    free
                }
                if (open && from < 0) from = piece
                if (!open && from >= 0) {
                    stones(ex, ez, dx, dz, from * length / pieces, piece * length / pieces, side)
                    from = -1
                }
            }
        }

        /** The same for the lap, as one smooth line around the bends. */
        private fun lapKerb(side: Float) {
            fun edge(i: Int, out: Float, at: Int, y: Float) {
                val offset = side * track.halfWidth + out
                q[at] = track.x[i] + track.dirZ[i] * offset; q[at + 1] = y; q[at + 2] = track.z[i] - track.dirX[i] * offset
            }
            val profile = profile(side)
            for (i in 0 until track.count) {
                val j = track.wrap(i + 1)
                val x = (track.x[i] + track.x[j]) / 2 + track.dirZ[i] * side * track.halfWidth
                val z = (track.z[i] + track.z[j]) / 2 - track.dirX[i] * side * track.halfWidth
                var free = true
                grid.each(x, z, 8f) { k ->
                    val o = town.streets[k]
                    if (k < city.streets.size && distanceToLine(x, z, o.x1, o.z1, o.x2, o.z2) < o.halfWidth - 0.3f) free = false
                }
                if (free) for (k in 1 until profile.size) {
                    val (l, ly) = profile[k - 1]
                    val (r, ry) = profile[k]
                    edge(i, l, 0, ly); edge(i, r, 3, ry); edge(j, l, 6, ly); edge(j, r, 9, ry)
                    mesh.quad(KERB)
                }
            }
        }

        /** Distance from the edge and height, from left to right, seen along the street. */
        private fun profile(side: Float) =
            if (side > 0f) listOf(0.42f to 0f, 0.36f to KERB_Y, 0.06f to KERB_Y, 0f to ROAD_Y) else listOf(0f to ROAD_Y, -0.06f to KERB_Y, -0.36f to KERB_Y, -0.42f to 0f)

        private fun stones(x: Float, z: Float, dx: Float, dz: Float, a: Float, b: Float, side: Float) {
            val profile = profile(side)
            for (k in 1 until profile.size) {
                val (l, ly) = profile[k - 1]
                val (r, ry) = profile[k]
                for ((at, along) in listOf(0 to a, 6 to b)) {
                    q[at] = x + dx * along + dz * l; q[at + 1] = ly; q[at + 2] = z + dz * along - dx * l
                    q[at + 3] = x + dx * along + dz * r; q[at + 4] = ry; q[at + 5] = z + dz * along - dx * r
                }
                mesh.quad(KERB)
            }
        }

        private fun zebra(zebra: Zebra) {
            val many = (zebra.halfWidth * 2 / 1.5f).toInt()
            for (k in 0 until many) {
                val beside = (k - (many - 1) / 2f) * 1.5f
                level(zebra.x + zebra.dirZ * beside, zebra.z - zebra.dirX * beside, zebra.dirX, zebra.dirZ, 3.6f, 0.75f, PAINT_Y, WHITE)
            }
        }

        private fun startLine() {
            val squares = 10
            val size = track.halfWidth * 2 / squares
            val dx = track.dirX[0]
            val dz = track.dirZ[0]
            for (row in 0..2) for (k in 0 until squares) {
                val beside = (k - (squares - 1) / 2f) * size
                val along = (row - 1) * size
                level(track.x[0] + dx * along + dz * beside, track.z[0] + dz * along - dx * beside, dx, dz, size, size, PAINT_Y, if ((row + k) % 2 == 0) WHITE else DARK)
            }
        }

        private fun rail(line: FloatArray) {
            for (k in 0 until line.size - 2 step 2) {
                val dx = line[k + 2] - line[k]
                val dz = line[k + 3] - line[k + 1]
                val length = sqrt(dx * dx + dz * dz)
                if (length < 0.1f) continue
                val ux = dx / length
                val uz = dz / length
                val x = (line[k] + line[k + 2]) / 2
                val z = (line[k + 1] + line[k + 3]) / 2
                level(x, z, ux, uz, length, 5.4f, BALLAST_Y, BALLAST)
                for (side in floatArrayOf(-1.25f, 1.25f)) level(x + uz * side, z - ux * side, ux, uz, length, 0.3f, RAIL_Y, STEEL)
                val sleepers = (length / 2.2f).toInt().coerceAtMost(200)
                for (s in 0 until sleepers) {
                    val at = (s + 0.5f) / sleepers
                    level(line[k] + dx * at, line[k + 1] + dz * at, ux, uz, 0.6f, 3.9f, SLEEPER_Y, WOOD)
                }
            }
        }

        private fun ramps() {
            val shape = track.shape
            val half = Track.RAMP_HALF
            for (i in 0 until track.count) {
                val j = track.wrap(i + 1)
                if (shape.y[i] <= 0f && shape.y[j] <= 0f) continue
                val yi = shape.y[i] + RAMP_Y
                val yj = shape.y[j] + RAMP_Y
                // Arrows up, and plain on the way down.
                val up = shape.y[j] > shape.y[i]
                row(0, track.x[i], track.z[i], track.dirX[i], track.dirZ[i], half, yi)
                row(6, track.x[j], track.z[j], track.dirX[j], track.dirZ[j], half, yj)
                mesh.quad(if (!up) RAMP_BACK else if (i % 2 == 0) RAMP else WHITE)
                for (side in floatArrayOf(1f, -1f)) {
                    val a = if (side > 0f) j else i
                    val b = if (side > 0f) i else j
                    for ((at, sample) in listOf(0 to a, 3 to b, 6 to a, 9 to b)) {
                        q[at] = track.x[sample] + track.dirZ[sample] * half * side
                        q[at + 1] = if (at < 6) 0f else shape.y[sample] + RAMP_Y
                        q[at + 2] = track.z[sample] - track.dirX[sample] * half * side
                    }
                    mesh.quad(RAMP_SIDE)
                }
            }
        }

        /** Two thin legs under a sign, and a board behind its edges. */
        private fun post(board: Board) {
            val alongX = board.faceZ
            val alongZ = -board.faceX
            val top = board.y + board.height / 2 - 0.1f
            for (side in floatArrayOf(-0.32f, 0.32f)) pole(board.x + alongX * board.width * side, board.z + alongZ * board.width * side, top)
        }

        private fun pole(x: Float, z: Float, top: Float) {
            val w = 0.11f
            val around = floatArrayOf(w, w, w, -w, -w, -w, -w, w)
            for (k in 0 until 4) {
                val ax = x + around[k * 2]; val az = z + around[k * 2 + 1]
                val bx = x + around[(k + 1) % 4 * 2]; val bz = z + around[(k + 1) % 4 * 2 + 1]
                q[0] = bx; q[1] = -0.2f; q[2] = bz
                q[3] = ax; q[4] = -0.2f; q[5] = az
                q[6] = bx; q[7] = top; q[8] = bz
                q[9] = ax; q[10] = top; q[11] = az
                mesh.quad(POLE)
            }
        }
    }

    companion object {
        /** Ground behind the pavements. */
        const val FIELD_Y = -0.35f
        private const val SIZE = 1200f
        private const val GREEN_Y = -0.22f
        private const val WATER_Y = -0.16f
        private const val BALLAST_Y = -0.1f
        private const val SLEEPER_Y = -0.04f
        private const val RAIL_Y = 0.04f
        private const val ROAD_Y = Track.ROAD_HEIGHT
        private const val PAINT_Y = ROAD_Y + 0.04f
        private const val RAMP_Y = ROAD_Y + 0.08f
        internal const val KERB_Y = 0.24f
        private val FIELD = floatArrayOf(0.5f, 0.56f, 0.2f)
        private val GREEN = floatArrayOf(0.13f, 0.5f, 0.05f)
        private val PAVEMENT = floatArrayOf(0.72f, 0.58f, 0.42f)
        private val ROAD = floatArrayOf(0.12f, 0.115f, 0.17f)
        private val KERB = floatArrayOf(0.8f, 0.78f, 0.74f)
        private val WATER = floatArrayOf(0.05f, 0.4f, 0.75f)
        private val WHITE = floatArrayOf(0.9f, 0.9f, 0.88f)
        private val DARK = floatArrayOf(0.02f, 0.02f, 0.03f)
        private val BALLAST = floatArrayOf(0.34f, 0.29f, 0.26f)
        private val STEEL = floatArrayOf(0.5f, 0.52f, 0.58f)
        private val WOOD = floatArrayOf(0.2f, 0.11f, 0.06f)
        private val RAMP = floatArrayOf(1f, 0.32f, 0.02f)
        private val RAMP_BACK = floatArrayOf(0.95f, 0.5f, 0.05f)
        private val RAMP_SIDE = floatArrayOf(0.02f, 0.3f, 0.85f)
        private val POLE = floatArrayOf(0.3f, 0.32f, 0.38f)
    }
}
