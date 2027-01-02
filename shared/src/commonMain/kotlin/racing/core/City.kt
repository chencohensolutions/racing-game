package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A building beside the track, in game metres. Colours are linear red, green and blue. */
class Building(val outline: FloatArray, val floors: Int, val height: Float, val walls: FloatArray, val roof: FloatArray, val pointed: Boolean)

/** A piece of street that is not part of the race. */
class SideStreet(val x1: Float, val z1: Float, val x2: Float, val z2: Float, val halfWidth: Float)

/** From this sample of the track on, the race is on the street [name]. */
class StreetSign(val sample: Int, val name: String)

class City(val buildings: List<Building>, val sideStreets: List<SideStreet>, val water: List<FloatArray>, val signs: List<StreetSign>) {
    /** The street at a sample of the track, or null when it has no name. */
    fun streetAt(sample: Int): String? = (signs.lastOrNull { it.sample <= sample } ?: signs.lastOrNull())?.name?.ifEmpty { null }
}

/**
 * Turns the streets and buildings around the player into a race.
 *
 * Everything is [SCALE] times as large as in reality, because karts are fast and race eight at a time. Buildings that
 * would still stand in the way move back a little.
 */
object CityTracks {
    const val SCALE = 1.8f

    private const val HALF_WIDTH = 7.5f
    private const val FLOOR_HEIGHT = 3.5f

    /** Free ground from the centre line to the closest wall. */
    private const val CLEAR = HALF_WIDTH + 3.6f
    private const val SEE_BUILDINGS = 170f
    private const val SEE_TOWERS = 300f
    private const val SEE_STREETS = 180f
    private const val MOST_BUILDINGS = 1100
    private const val MOST_TREES = 220

    /**
     * Up to [most] different races, the best first. Empty when the streets here don't make a round trip, such as
     * in the middle of nowhere. This takes a moment, so don't call it on the thread that draws.
     */
    fun routes(map: StreetMap, seed: Int = 1, most: Int = 6): List<CityRoute> {
        val picked = mutableListOf<StreetRoute>()
        for (route in StreetRouteFinder(map, SCALE, HALF_WIDTH).find(seed)) {
            if (picked.none { alike(it, route) }) picked += route
            if (picked.size == most) break
        }
        return picked.map { CityRoute(map, it) }
    }

    /** True when most of one route is on the other. */
    private fun alike(a: StreetRoute, b: StreetRoute): Boolean {
        val grid = Nearby(20f)
        for (i in 0 until b.points.size / 2) grid.add(i, b.points[i * 2], b.points[i * 2 + 1])
        val n = a.points.size / 2
        val shared = (0 until n).count { i ->
            var near = false
            grid.each(a.points[i * 2], a.points[i * 2 + 1], 20f) { near = true }
            near
        }
        return shared > n * 0.75f
    }

    internal fun build(map: StreetMap, route: StreetRoute): TrackLayout {
        val line = startNearPlayer(route)
        // The road, flat and without buildings, only to see what is where.
        val plan = Track("", line.points, HALF_WIDTH)
        val buildings = buildings(map, plan)
        val walls = Nearby(25f)
        for ((i, building) in buildings.withIndex()) eachSide(building.outline) { ax, az, bx, bz -> walls.add(i, ax, az, bx, bz) }
        fun space(px: Float, pz: Float, reach: Float): Float {
            var free = reach
            walls.each(px, pz, reach) { free = minOf(free, distanceTo(buildings[it].outline, px, pz)) }
            return free
        }
        val names = line.names
        val busiest = names.filterNotNull().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val track = Track(
            name = busiest ?: "Your streets",
            controlPoints = line.points,
            halfWidth = HALF_WIDTH,
            reliefs = reliefs(plan),
            space = { px, pz -> space(px, pz, 30f) },
        )
        val streets = sideStreets(map, track)
        val city = City(buildings, streets, water(map, track), signs(track, line))
        return TrackLayout(track, scenery(track, streets, ::space), city)
    }

    /** Moves the start to a straight piece close to the player. */
    private fun startNearPlayer(route: StreetRoute): StreetRoute {
        val p = route.points
        val n = p.size / 2
        fun away(i: Int) = sqrt(p[i * 2] * p[i * 2] + p[i * 2 + 1] * p[i * 2 + 1])
        fun heading(i: Int): Float {
            val a = (i + n) % n
            val b = (a + 1) % n
            return atan2(p[b * 2] - p[a * 2], p[b * 2 + 1] - p[a * 2 + 1])
        }
        val start = (0 until n).minBy { i ->
            // The karts wait on the 32 metres behind the start line.
            val straight = (-9..9).maxOf { abs(wrapAngle(heading(i + it) - heading(i))) }
            away(i) + max(0f, straight - 0.12f) * 250f
        }
        val points = FloatArray(n * 2) { p[(it + start * 2) % (n * 2)] }
        return StreetRoute(points, List(n) { route.names[(it + start) % n] })
    }

    /** Ramps and hills where the street is straight enough to land. */
    private fun reliefs(track: Track): List<Relief> {
        val reliefs = mutableListOf<Relief>()
        var at = 90f
        while (at < track.length - 170f) {
            val i = track.indexAt(at)
            val relief = when {
                track.sharpestTurn(i, 105f) < 0.008f -> Jump(at + 12f, rise = 24f, fall = 18f, height = 2.8f)
                track.sharpestTurn(i, 90f) < 0.03f -> Hill(at, length = 90f, height = 4.5f)
                else -> null
            }
            if (relief == null) at += 10f else {
                reliefs += relief
                at += 260f
            }
        }
        return reliefs
    }

    private fun buildings(map: StreetMap, track: Track): List<Building> {
        val road = Nearby(20f)
        for (i in 0 until track.count) road.add(i, track.x[i], track.z[i])
        val near = mutableListOf<Pair<Float, Building>>()
        for (footprint in map.buildings) {
            val area = abs(areaOf(footprint.outline))
            if (area < 12f) continue
            val floors = StreetMap.floorsOf(footprint)
            val height = (footprint.height?.let { maxOf(it, 2.5f) * 1.1f } ?: (floors * FLOOR_HEIGHT)).coerceAtMost(230f)
            val size = footprint.outline.size
            var shape = FloatArray(size) { footprint.outline[it] * SCALE }
            val away = distanceToRoad(shape, track, step = 6)
            if (away > if (height > 30f) SEE_TOWERS else SEE_BUILDINGS) continue
            if (away < CLEAR + 12f) shape = outOfTheWay(shape, track, road) ?: continue
            near += away to dress(footprint, shape, floors, height)
        }
        return near.sortedBy { it.first }.take(MOST_BUILDINGS).map { it.second }
    }

    private fun distanceToRoad(shape: FloatArray, track: Track, step: Int): Float {
        var best = Float.MAX_VALUE
        for (i in 0 until track.count step step) for (k in shape.indices step 2) {
            val dx = shape[k] - track.x[i]
            val dz = shape[k + 1] - track.z[i]
            best = minOf(best, dx * dx + dz * dz)
        }
        return sqrt(best)
    }

    /** Moves a building back from the road, or makes it smaller when that is not enough. Null when there is no place for it. */
    private fun outOfTheWay(original: FloatArray, track: Track, road: Nearby): FloatArray? {
        var shape = original
        repeat(10) { round ->
            var worst = CLEAR
            var pushX = 0f
            var pushZ = 0f
            val middleX = average(shape, 0)
            val middleZ = average(shape, 1)
            var reach = 0f
            for (k in shape.indices step 2) reach = maxOf(reach, sqrt((shape[k] - middleX) * (shape[k] - middleX) + (shape[k + 1] - middleZ) * (shape[k + 1] - middleZ)))
            road.each(middleX, middleZ, reach + CLEAR) { i ->
                val free = distanceTo(shape, track.x[i], track.z[i])
                if (free < worst) {
                    worst = free
                    // Square to the road, to the side where most of the building is.
                    val side = if (track.offsetAt(middleX, middleZ, i) < 0f) -1f else 1f
                    pushX = track.dirZ[i] * side
                    pushZ = -track.dirX[i] * side
                }
            }
            if (worst >= CLEAR) return shape
            val push = minOf(CLEAR - worst + 0.1f, 7f)
            val size = if (round < 3) 1f else 0.85f
            shape = FloatArray(shape.size) {
                val middle = if (it % 2 == 0) middleX else middleZ
                middle + (shape[it] - middle) * size + push * if (it % 2 == 0) pushX else pushZ
            }
        }
        return null
    }

    private fun average(shape: FloatArray, axis: Int): Float {
        var sum = 0f
        for (k in axis until shape.size step 2) sum += shape[k]
        return sum / (shape.size / 2)
    }

    private fun dress(footprint: Footprint, shape: FloatArray, floors: Int, height: Float): Building {
        // Mixed up, so neighbours don't get the same colour.
        val pick = (footprint.seed * 48271 ushr 8) and 0xffff
        val corners = shape.size / 2
        val pointed = floors <= 2 && corners in 4..6 && isConvex(shape) && abs(areaOf(shape)) < 260f * SCALE * SCALE
        val walls = Colours.read(footprint.colour) ?: WALLS[pick % WALLS.size]
        val roof = if (pointed) POINTED_ROOFS[pick / 7 % POINTED_ROOFS.size] else FLAT_ROOFS[pick / 7 % FLAT_ROOFS.size]
        return Building(shape, floors, height, walls, roof, pointed)
    }

    private fun isConvex(shape: FloatArray): Boolean {
        val n = shape.size / 2
        val turn = if (areaOf(shape) < 0f) -1f else 1f
        return (0 until n).all { i ->
            val a = i * 2; val b = (i + 1) % n * 2; val c = (i + 2) % n * 2
            turn * ((shape[c] - shape[b]) * (shape[b + 1] - shape[a + 1]) - (shape[b] - shape[a]) * (shape[c + 1] - shape[b + 1])) > -0.5f
        }
    }

    /** All other streets close by, cut off where the race passes. */
    private fun sideStreets(map: StreetMap, track: Track): List<SideStreet> {
        val road = Nearby(20f)
        for (i in 0 until track.count) road.add(i, track.x[i], track.z[i])
        val far = Nearby(60f)
        for (i in 0 until track.count step 8) far.add(i, track.x[i], track.z[i])
        val streets = mutableListOf<SideStreet>()
        for (street in map.streets) {
            val half = when (street.kind) {
                "primary", "secondary" -> 7f
                "tertiary" -> 6f
                else -> 4.8f
            }
            val ax = street.x1 * SCALE; val az = street.z1 * SCALE
            val bx = street.x2 * SCALE; val bz = street.z2 * SCALE
            val length = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
            val pieces = maxOf(1, (length / 5f).roundToInt())
            var from = -1
            // Joins pieces that are free, so there are few of them.
            for (piece in 0..pieces) {
                val free = piece < pieces && run {
                    val t = (piece + 0.5f) / pieces
                    val px = ax + (bx - ax) * t
                    val pz = az + (bz - az) * t
                    var close = false
                    far.each(px, pz, SEE_STREETS) { close = true }
                    // The corners of this piece must stay off the kerb too.
                    val needed = track.halfWidth + Track.KERB_WIDTH + half * 0.6f
                    if (close) road.each(px, pz, needed) { i ->
                        val dx = px - track.x[i]
                        val dz = pz - track.z[i]
                        if (dx * dx + dz * dz < needed * needed) close = false
                    }
                    close
                }
                if (free && from < 0) from = piece
                if (!free && from >= 0) {
                    val s = from / pieces.toFloat()
                    val e = piece / pieces.toFloat()
                    streets += SideStreet(ax + (bx - ax) * s, az + (bz - az) * s, ax + (bx - ax) * e, az + (bz - az) * e, half)
                    from = -1
                }
            }
        }
        return streets
    }

    private fun water(map: StreetMap, track: Track): List<FloatArray> = map.water.map { shape -> FloatArray(shape.size) { shape[it] * SCALE } }.filter { shape ->
        // A lake under the road would look odd, so it has to be beside it.
        (0 until track.count step 3).all { distanceTo(shape, track.x[it], track.z[it]) > track.halfWidth + 12f } && distanceToRoad(shape, track, step = 8) < 400f
    }

    private fun signs(track: Track, line: StreetRoute): List<StreetSign> {
        val signs = mutableListOf<StreetSign>()
        val n = line.names.size
        fun nameAt(i: Int) = line.names[(i % n + n) % n].orEmpty()
        var hint = 0
        for (i in 0 until n) {
            hint = track.nearest(line.points[i * 2], line.points[i * 2 + 1], if (i == 0) -1 else hint)
            val name = nameAt(i)
            if (name == signs.lastOrNull()?.name) continue
            // Skips the few metres of another street in the middle of a crossing.
            if (signs.isNotEmpty() && (1..5).any { nameAt(i + it) != name }) continue
            signs += StreetSign(if (signs.isEmpty()) 0 else hint, name)
        }
        return signs
    }

    private fun scenery(track: Track, streets: List<SideStreet>, space: (Float, Float, Float) -> Float): List<Prop> {
        val props = mutableListOf<Prop>()
        val random = GameRandom(11)
        val road = Nearby(20f)
        for (i in 0 until track.count) road.add(i, track.x[i], track.z[i])
        val crossings = Nearby(20f)
        for ((i, s) in streets.withIndex()) crossings.add(i, s.x1, s.z1, s.x2, s.z2)
        val trees = Nearby(8f)
        var treeCount = 0

        fun tree(px: Float, pz: Float): Boolean {
            if (treeCount >= MOST_TREES) return false
            var closest = -1
            var away = 40f
            road.each(px, pz, 40f) { i ->
                val d = sqrt((px - track.x[i]) * (px - track.x[i]) + (pz - track.z[i]) * (pz - track.z[i]))
                if (d < away) { away = d; closest = i }
            }
            if (closest < 0 || away < track.limit(closest) + 2.6f) return false
            if (space(px, pz, 2.2f) < 2.2f) return false
            var free = true
            crossings.each(px, pz, 9f) { k -> val s = streets[k]; if (distanceToLine(px, pz, s.x1, s.z1, s.x2, s.z2) < s.halfWidth + 1f) free = false }
            trees.each(px, pz, 6f) { free = false }
            if (!free) return false
            trees.add(treeCount++, px, pz)
            val kind = when (random.nextInt(24)) {
                0 -> PropKind.ICE_CREAM
                1 -> PropKind.CUPCAKE
                in 2..10 -> PropKind.TREE_LIME
                else -> PropKind.TREE_GREEN
            }
            val y = TrackGeometry.groundHeight(away - track.halfWidth, track.shape.y[closest]).coerceAtLeast(TrackGeometry.CITY_FIELD_Y)
            props += Prop(kind, px, y - 0.1f, pz, random.next() * TWO_PI, 0.75f + random.next() * 0.35f)
            return true
        }

        for (share in floatArrayOf(0f, 0.36f, 0.7f)) {
            val i = track.indexAt(14f + share * track.length)
            props += Prop(PropKind.DONUT_ARCH, track.x[i], track.shape.y[i], track.z[i], atan2(track.dirX[i], track.dirZ[i]), 1.5f * HALF_WIDTH / 8.5f)
        }
        var d = 10f
        while (d < track.length) {
            val i = track.indexAt(d)
            for (side in intArrayOf(-1, 1)) for (attempt in 0..1) {
                val offset = side * (track.limit(i) + 3f + random.next() * 5f)
                if (tree(track.x[i] + track.dirZ[i] * offset, track.z[i] - track.dirX[i] * offset)) break
            }
            d += 15f
        }
        val reach = (0 until track.count).maxOf { maxOf(abs(track.x[it] - track.middleX), abs(track.z[it] - track.middleZ)) }
        for (k in 0 until 18) {
            val angle = k / 18f * TWO_PI
            val scale = 44f + random.next() * 30f
            val distance = reach * 1.3f + SEE_BUILDINGS + scale * Tracks.HILL_RADIUS
            props += Prop(PropKind.HILL, track.middleX + sin(angle) * distance, TrackGeometry.CITY_FIELD_Y, track.middleZ + cos(angle) * distance, 0f, scale)
        }
        for (k in 0 until 12) {
            val angle = (k + 0.5f) / 12f * TWO_PI
            props += Prop(PropKind.CLOUD, track.middleX + sin(angle) * reach, 110f + random.next() * 50f, track.middleZ + cos(angle) * reach, angle, 10f + random.next() * 6f)
        }
        return props
    }

    private inline fun eachSide(shape: FloatArray, see: (Float, Float, Float, Float) -> Unit) {
        for (i in shape.indices step 2) {
            val j = (i + 2) % shape.size
            see(shape[i], shape[i + 1], shape[j], shape[j + 1])
        }
    }

    private val WALLS = listOf("ffe3b0", "ffc9a3", "ffd35c", "ff9f8a", "a9e3d0", "a8d4ff", "f6f0e2", "d9c5ff", "ffb7cf", "c8e68a").map { Colours.hex(it) }
    private val FLAT_ROOFS = listOf("d8d2c8", "c9d3dc", "e6dccb").map { Colours.hex(it) }
    private val POINTED_ROOFS = listOf("e0533a", "d9743a", "b8503f", "4f7fc4").map { Colours.hex(it) }
}

/** One way to race around the block. [layout] does the heavy work the first time. */
class CityRoute internal constructor(private val map: StreetMap, private val route: StreetRoute) {
    /** The line of the lap as x and z, for a small map. North is +z, and west is +x. */
    val line: FloatArray get() = route.points

    /** Length of a lap in real metres. */
    val realMetres: Int get() = (route.points.size / 2 * StreetRouteFinder.SPACING / CityTracks.SCALE).roundToInt()

    /** Streets of the lap, in the order of the longest first. */
    val streets: List<String> = route.names.filterNotNull().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    val layout: TrackLayout by lazy { CityTracks.build(map, route) }
}

/** Reads the colours people write on the map. */
internal object Colours {
    private val NAMES = mapOf(
        "white" to "f4f2ea", "beige" to "f1dfb8", "yellow" to "ffd84f", "red" to "e2503f", "brown" to "a86b45", "grey" to "b4b4b8", "gray" to "b4b4b8",
        "black" to "3c3a44", "blue" to "4f8fe0", "green" to "6fbf5a", "orange" to "ff9a3d", "pink" to "ff9fc0", "lightgrey" to "d4d4d6", "lightgray" to "d4d4d6",
        "darkgrey" to "7c7c84", "darkgray" to "7c7c84", "silver" to "c4c8cc", "cream" to "fff0cc", "ivory" to "fffbe8", "wheat" to "f3dcae", "linen" to "f8ecdf", "oldlace" to "fbf2e0",
        "salmon" to "f79a86", "gold" to "ffcf3a", "khaki" to "e8dc98", "lightyellow" to "fff6b8", "lightblue" to "a8d4f0", "tan" to "dcb68a", "maroon" to "8e3b38",
    )

    fun read(text: String?): FloatArray? {
        val name = text?.trim()?.lowercase() ?: return null
        NAMES[name]?.let { return hex(it) }
        val digits = name.removePrefix("#")
        if (!name.startsWith("#") || digits.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return when (digits.length) {
            6 -> hex(digits)
            3 -> hex(digits.map { "$it$it" }.joinToString(""))
            else -> null
        }
    }

    /** Screens store colours with a curve. The light calculation needs them without it. */
    fun hex(digits: String) = FloatArray(3) {
        val c = digits.substring(it * 2, it * 2 + 2).toInt(16) / 255f
        c * c * (c * 0.305f + 0.682f) + c * 0.0125f
    }
}
