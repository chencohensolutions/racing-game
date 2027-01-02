package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A building beside the track, in game metres. Colours are linear red, green and blue. */
class Building(val outline: FloatArray, val floors: Int, val height: Float, val walls: FloatArray, val roof: FloatArray, val pointed: Boolean, val kind: PlaceKind?, internal val original: FloatArray)

enum class BoardKind { STREET, HOUSE_NUMBER, NAME, PICTURE }

/**
 * A sign with real words from the map. Its middle is at x, y, z, and its front faces the direction [faceX], [faceZ].
 * [place] is what it belongs to, and [post] is true when it stands on its own.
 */
class Board(
    val kind: BoardKind, val text: String, val place: PlaceKind?,
    val x: Float, val y: Float, val z: Float, val faceX: Float, val faceZ: Float,
    val width: Float, val height: Float, val twoSided: Boolean, val post: Boolean,
)

/**
 * The wall of a building that faces the street, at a shop, school or so on. x, z is the middle on the ground, and [outX], [outZ]
 * points to the street. The name is between [low] and [high]. [isWhole] is true when the place is the whole building, not a shop in it.
 */
class Front(
    val kind: PlaceKind, val icon: String, val building: Building,
    val x: Float, val z: Float, val outX: Float, val outZ: Float, val width: Float, val low: Float, val high: Float, val isWhole: Boolean,
)

/** A zebra crossing: white stripes across a street that runs along [dirX], [dirZ]. */
internal class Zebra(val x: Float, val z: Float, val dirX: Float, val dirZ: Float, val halfWidth: Float)

/** Everything around a lap through real streets. */
class City internal constructor(
    val buildings: List<Building>,
    val streets: List<TownStreet>,
    val boards: List<Board>,
    internal val fronts: List<Front>,
    internal val zebras: List<Zebra>,
    internal val water: List<FloatArray>,
    internal val greens: List<FloatArray>,
    internal val rails: List<FloatArray>,
)

/**
 * Turns the streets and buildings around the player into a race.
 *
 * Karts can drive on every street. Everything is [SCALE] times as large as in reality, because karts are fast and race eight at a time. Buildings that
 * would still stand in the way move back a little.
 */
object CityTracks {
    const val SCALE = 1.8f

    private const val HALF_WIDTH = 7.5f
    private const val FLOOR_HEIGHT = 3.5f

    /** Free ground from the edge of a street to the closest wall. */
    const val PAVEMENT = 3.6f
    private const val SEE_STREETS = 320f
    private const val SEE_BUILDINGS = 230f
    private const val SEE_TOWERS = 330f
    private const val MOST_BUILDINGS = 1500
    private const val MOST_TREES = 320

    /**
     * Up to [most] different races, the best first. Empty when the streets here don't make a round trip, such as
     * in the middle of nowhere. This takes a moment, so don't call it on the thread that draws.
     */
    fun routes(map: StreetMap, seed: Int = 1, most: Int = 6): List<CityRoute> {
        val picked = mutableListOf<StreetRoute>()
        for (route in StreetRouteFinder(map, SCALE, HALF_WIDTH).find(seed).sortedBy { it.score - interest(map, it) }) {
            if (picked.none { alike(it, route) }) picked += route
            if (picked.size == most) break
        }
        return picked.map { CityRoute(map, it) }
    }

    /** How much there is to recognize along a route, from 0 to 3: shops and schools, and streets with houses on them. */
    private fun interest(map: StreetMap, route: StreetRoute): Float {
        val n = route.points.size / 2
        val lap = Nearby(50f)
        for (i in 0 until n) lap.add(i, route.points[i * 2], route.points[i * 2 + 1])
        val places = map.places.count { place ->
            var near = false
            lap.each(place.x * SCALE, place.z * SCALE, 30f) { near = true }
            near
        }
        val built = BooleanArray(n)
        for (b in map.buildings) lap.each(b.outline[0] * SCALE, b.outline[1] * SCALE, 15f) { built[it] = true }
        return minOf(places, 25) / 12.5f + built.count { it } / n.toFloat()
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
        val line = startNearPlayer(map, route)
        // The lap without ramps, to see what is where.
        val plan = Track("", line.points, HALF_WIDTH)
        val lap = Nearby(20f)
        for (i in 0 until plan.count) lap.add(i, plan.x[i], plan.z[i])
        val streets = streets(map, plan, lap)
        val crossings = crossings(map, plan)
        val buildings = buildings(map, plan, lap, streets)
        val roads = streets + lapStreets(plan)
        val gates = gates(plan, Town(roads, emptyList(), intArrayOf(0)))
        val busiest = line.names.filterNotNull().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val track = Track(
            name = busiest ?: "Your streets",
            controlPoints = line.points,
            halfWidth = HALF_WIDTH,
            reliefs = ramps(plan, gates, crossings),
            town = Town(roads, buildings.map { it.outline }, gates),
        )
        val near = SEE_BUILDINGS
        val water = scaled(map.water, plan, 400f).filter { shape -> (0 until plan.count step 3).all { distanceTo(shape, plan.x[it], plan.z[it]) > HALF_WIDTH + 12f } }
        val greens = scaled(map.greens, plan, near)
        val signs = CitySigns(map, track, streets, crossings, buildings)
        checkNotNull(track.town).shopFronts = signs.shopFronts()
        val city = City(buildings, streets, signs.boards, signs.fronts, zebras(streets, crossings, lap), water, greens, rails(map, plan))
        return TrackLayout(track, scenery(track, city), city)
    }

    private fun scaled(shapes: List<FloatArray>, track: Track, reach: Float) =
        shapes.map { shape -> FloatArray(shape.size) { shape[it] * SCALE } }.filter { distanceToRoad(it, track, step = 8) < reach }

    private fun rails(map: StreetMap, track: Track): List<FloatArray> = map.rails.map { rail -> FloatArray(rail.size) { rail[it] * SCALE } }.filter { rail ->
        // Long straight lines have few corners, so look between them too.
        (0 until rail.size - 2 step 2).any { k -> (0 until track.count step 10).any { distanceToLine(track.x[it], track.z[it], rail[k], rail[k + 1], rail[k + 2], rail[k + 3]) < SEE_STREETS } }
    }

    /** All streets near the lap, as wide as their kind. */
    private fun streets(map: StreetMap, track: Track, lap: Nearby): List<TownStreet> {
        val far = Nearby(80f)
        for (i in 0 until track.count step 8) far.add(i, track.x[i], track.z[i])
        fun isLap(px: Float, pz: Float, dx: Float, dz: Float): Boolean {
            var found = false
            lap.each(px, pz, 3f) { i ->
                val ex = px - track.x[i]
                val ez = pz - track.z[i]
                if (ex * ex + ez * ez < 9f && abs(dx * track.dirX[i] + dz * track.dirZ[i]) > 0.9f) found = true
            }
            return found
        }
        val streets = mutableListOf<TownStreet>()
        for (street in map.streets) {
            val ax = street.x1 * SCALE; val az = street.z1 * SCALE
            val bx = street.x2 * SCALE; val bz = street.z2 * SCALE
            val length = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
            if (length < 0.05f) continue
            var near = false
            far.each(ax, az, bx, bz, SEE_STREETS) { near = true }
            if (!near) continue
            val dx = (bx - ax) / length
            val dz = (bz - az) / length
            val onLap = floatArrayOf(0.3f, 0.5f, 0.7f).count { t -> isLap(ax + (bx - ax) * t, az + (bz - az) * t, dx, dz) } >= 2
            val half = when (street.kind) {
                "trunk", "primary", "secondary" -> 7.5f
                "tertiary" -> 6.5f
                else -> 5.5f
            }
            streets += TownStreet(street.name, ax, az, bx, bz, if (onLap) HALF_WIDTH else half, onLap)
        }
        return streets
    }

    /** The lap cuts the corners of the real streets a little, so it is a street of its own there. */
    private fun lapStreets(track: Track): List<TownStreet> = (0 until track.count step LAP_PIECE).map { i ->
        val j = if (i + LAP_PIECE >= track.count) 0 else i + LAP_PIECE
        TownStreet(null, track.x[i], track.z[i], track.x[j], track.z[j], HALF_WIDTH, onLap = true)
    }

    private const val LAP_PIECE = 3

    /** Places near the lap where three or more streets meet. */
    private fun crossings(map: StreetMap, track: Track): List<Crossing> {
        val arms = HashMap<Int, MutableList<Arm>>()
        for (s in map.streets) for (start in listOf(true, false)) {
            val x = (if (start) s.x1 else s.x2) * SCALE
            val z = (if (start) s.z1 else s.z2) * SCALE
            val dx = (if (start) s.x2 else s.x1) * SCALE - x
            val dz = (if (start) s.z2 else s.z1) * SCALE - z
            val length = sqrt(dx * dx + dz * dz)
            if (length > 0.05f) arms.getOrPut(if (start) s.from else s.to) { mutableListOf() } += Arm(s.name, x, z, dx / length, dz / length)
        }
        return arms.values.filter { it.size >= 3 }.map { Crossing(it[0].x, it[0].z, it) }.filter { c ->
            (0 until track.count step 6).any { i -> (c.x - track.x[i]) * (c.x - track.x[i]) + (c.z - track.z[i]) * (c.z - track.z[i]) < 160f * 160f }
        }
    }

    /** One after each turn, and more on long streets. */
    private fun gates(track: Track, town: Town): IntArray {
        val turns = mutableListOf<Float>()
        var turned = 0f
        for (i in 0 until track.count) {
            val bend = track.curvature(i)
            if (abs(bend) > 0.012f) turned += bend * track.step else {
                if (abs(turned) > 0.6f) turns += i * track.step + 24f
                turned = 0f
            }
        }
        val gates = mutableListOf(0f)
        for (at in turns + track.length) {
            if (at > track.length) continue
            val last = gates.last()
            // Halfway on a long street, so nobody can cut across.
            val more = ((at - last) / 260f).toInt()
            for (k in 1..more) gates += last + (at - last) * k / (more + 1)
            if (at < track.length - 70f && at - gates.last() > 70f) gates += at
        }
        for (k in 1 until gates.size) {
            val before = gates[k - 1] + 50f
            val after = (gates.getOrNull(k + 1) ?: track.length) - 50f
            // Both legs of the arch stand beside the streets, so not at a crossing.
            gates[k] = (0..40).map { gates[k] + (if (it % 2 == 0) it else -it - 1) * 2f }.firstOrNull { it in before..after && isClear(track, town, it) } ?: gates[k]
        }
        return gates.map { track.indexAt(it) }.distinct().toIntArray()
    }

    private fun isClear(track: Track, town: Town, metres: Float): Boolean {
        val i = track.indexAt(metres)
        return floatArrayOf(-ARCH_LEG, ARCH_LEG).none { town.isStreet(track.x[i] + track.dirZ[i] * it, track.z[i] - track.dirX[i] * it, 1.4f) }
    }

    private fun zebras(streets: List<TownStreet>, crossings: List<Crossing>, lap: Nearby): List<Zebra> {
        val grid = Nearby(20f)
        for ((i, s) in streets.withIndex()) grid.add(i, s.x1, s.z1, s.x2, s.z2)
        val zebras = mutableListOf<Zebra>()
        for (c in crossings) for (arm in c.arms) {
            // Just outside all the other streets here.
            var out = 9f
            while (out < 26f) {
                val px = c.x + arm.dirX * out
                val pz = c.z + arm.dirZ * out
                var own = -1
                var busy = false
                grid.each(px, pz, 12f) { i ->
                    val s = streets[i]
                    val d = distanceToLine(px, pz, s.x1, s.z1, s.x2, s.z2)
                    val length = sqrt((s.x2 - s.x1) * (s.x2 - s.x1) + (s.z2 - s.z1) * (s.z2 - s.z1))
                    val same = abs(((s.x2 - s.x1) * arm.dirX + (s.z2 - s.z1) * arm.dirZ) / length) > 0.95f
                    if (same && d < 1f) own = i else if (!same && d < s.halfWidth + 3.4f || same && d < s.halfWidth) busy = true
                }
                if (own < 0) break
                if (!busy) {
                    val s = streets[own]
                    var close = true
                    if (s.onLap) { close = false; lap.each(px, pz, 2f) { close = true } }
                    val zebra = Zebra(px, pz, arm.dirX, arm.dirZ, s.halfWidth)
                    if (close && zebras.none { touch(it, zebra) }) zebras += zebra
                    break
                }
                out += 2f
            }
        }
        return zebras
    }

    private fun touch(a: Zebra, b: Zebra): Boolean {
        for (i in -2..2) for (j in -2..2) {
            val dx = a.x + a.dirZ * a.halfWidth * i / 2 - b.x - b.dirZ * b.halfWidth * j / 2
            val dz = a.z - a.dirX * a.halfWidth * i / 2 - b.z + b.dirX * b.halfWidth * j / 2
            if (dx * dx + dz * dz < 36f) return true
        }
        return false
    }

    /** Moves the start to a straight piece close to the player, and not on a crossing. */
    private fun startNearPlayer(map: StreetMap, route: StreetRoute): StreetRoute {
        val meeting = map.streets.flatMap { listOf(Triple(it.from, it.x1, it.z1), Triple(it.to, it.x2, it.z2)) }.groupBy { it.first }.values.filter { it.size >= 3 }
        val crossings = Nearby(20f)
        for ((i, c) in meeting.withIndex()) crossings.add(i, c[0].second * SCALE, c[0].third * SCALE)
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
            var busy = 0f
            crossings.each(p[i * 2], p[i * 2 + 1], 20f) { k ->
                val dx = meeting[k][0].second * SCALE - p[i * 2]
                val dz = meeting[k][0].third * SCALE - p[i * 2 + 1]
                if (dx * dx + dz * dz < 20f * 20f) busy = 60f
            }
            away(i) + max(0f, straight - 0.12f) * 250f + busy
        }
        val points = FloatArray(n * 2) { p[(it + start * 2) % (n * 2)] }
        return StreetRoute(points, List(n) { route.names[(it + start) % n] })
    }

    /** A few ramps, where the street is straight and nobody comes from the side. */
    private fun ramps(track: Track, gates: IntArray, crossings: List<Crossing>): List<Relief> {
        val ramps = mutableListOf<Relief>()
        var at = 90f
        while (at < track.length - 150f && ramps.size < 4) {
            val i = track.indexAt(at)
            val isFree = track.sharpestTurn(i, 100f) < 0.008f &&
                gates.none { it * track.step in at - 12f..at + 80f } &&
                crossings.none { c -> (0..30).any { k -> val j = track.wrap(i + k); abs(c.x - track.x[j]) < 12f && abs(c.z - track.z[j]) < 12f } }
            if (isFree) {
                ramps += Jump(at, rise = 22f, fall = 14f, height = 2.6f)
                at += 380f
            } else at += 8f
        }
        return ramps
    }

    private fun buildings(map: StreetMap, track: Track, lap: Nearby, streets: List<TownStreet>): List<Building> {
        val free = FreeGround(track, streets)
        val near = mutableListOf<Pair<Float, Building>>()
        val kinds = kindsOf(map)
        for ((i, footprint) in map.buildings.withIndex()) {
            val area = abs(areaOf(footprint.outline))
            if (area < 12f) continue
            val floors = StreetMap.floorsOf(footprint)
            val height = (footprint.height?.let { maxOf(it, 2.5f) * 1.1f } ?: (floors * FLOOR_HEIGHT)).coerceAtMost(230f)
            val original = FloatArray(footprint.outline.size) { footprint.outline[it] * SCALE }
            val away = distanceToRoad(original, track, step = 6)
            if (away > if (height > 30f) SEE_TOWERS else SEE_BUILDINGS) continue
            near += away to dress(footprint, original, free.clear(original) ?: continue, floors, height, kinds[i])
        }
        return near.sortedBy { it.first }.take(MOST_BUILDINGS).map { it.second }
    }

    /** What the map says about a building, from the school, synagogue and so on inside it. */
    private fun kindsOf(map: StreetMap): Map<Int, PlaceKind> {
        val grid = Nearby(30f)
        for ((i, b) in map.buildings.withIndex()) eachSide(b.outline) { ax, az, bx, bz -> grid.add(i, ax, az, bx, bz) }
        val kinds = HashMap<Int, PlaceKind>()
        val shops = HashMap<Int, Int>()
        for (place in map.places) {
            var best = -1
            var closest = 8f
            grid.each(place.x, place.z, 40f) { i ->
                val d = distanceTo(map.buildings[i].outline, place.x, place.z)
                if (d < closest) { closest = d; best = i }
            }
            if (best < 0) continue
            if (place.kind !in SPECIAL || place.icon == "💊") shops[best] = (shops[best] ?: 0) + 1
            // Offices in a block of flats don't make the whole block special.
            else if (place.kind in OWN_HOUSE || (map.buildings[best].height ?: 0f) < 12f) kinds.getOrPut(best) { place.kind }
        }
        // And a house full of shops isn't a school.
        kinds.keys.removeAll { (shops[it] ?: 0) > 2 }
        return kinds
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

    /** Knows all streets, and moves buildings off them and their pavements. */
    private class FreeGround(track: Track, streets: List<TownStreet>) {
        // Points along all streets: place, direction, and how far a wall must be.
        private val at = ArrayList<FloatArray>()
        private val grid = Nearby(20f)

        init {
            fun add(x: Float, z: Float, dx: Float, dz: Float, half: Float) {
                grid.add(at.size, x, z)
                at += floatArrayOf(x, z, dx, dz, half + PAVEMENT)
            }
            for (i in 0 until track.count) add(track.x[i], track.z[i], track.dirX[i], track.dirZ[i], track.halfWidth)
            for (s in streets) {
                val length = sqrt((s.x2 - s.x1) * (s.x2 - s.x1) + (s.z2 - s.z1) * (s.z2 - s.z1))
                val pieces = maxOf(1, (length / 3f).roundToInt())
                for (k in 0..pieces) {
                    val t = k / pieces.toFloat()
                    add(s.x1 + (s.x2 - s.x1) * t, s.z1 + (s.z2 - s.z1) * t, (s.x2 - s.x1) / length, (s.z2 - s.z1) / length, s.halfWidth)
                }
            }
        }

        /** Moves a building back, or makes it smaller when that is not enough. Null when there is no place for it. */
        fun clear(original: FloatArray): FloatArray? {
            var shape = original
            repeat(14) { round ->
                var missing = 0f
                var pushX = 0f
                var pushZ = 0f
                val middleX = average(shape, 0)
                val middleZ = average(shape, 1)
                var reach = 0f
                for (k in shape.indices step 2) reach = maxOf(reach, sqrt((shape[k] - middleX) * (shape[k] - middleX) + (shape[k + 1] - middleZ) * (shape[k + 1] - middleZ)))
                grid.each(middleX, middleZ, reach + HALF_WIDTH + PAVEMENT) { i ->
                    val p = at[i]
                    val ex = middleX - p[0]
                    val ez = middleZ - p[1]
                    if (ex * ex + ez * ez > (reach + p[4]) * (reach + p[4])) return@each
                    val less = p[4] - distanceTo(shape, p[0], p[1])
                    if (less > missing) {
                        missing = less
                        // Square to the street, to the side where most of the building is.
                        val side = if (ex * p[3] - ez * p[2] < 0f) -1f else 1f
                        pushX = p[3] * side
                        pushZ = -p[2] * side
                    }
                }
                if (missing <= 0.05f) return shape
                val push = minOf(missing + 0.1f, 7f)
                val size = if (round < 2) 1f else 0.87f
                shape = FloatArray(shape.size) {
                    val middle = if (it % 2 == 0) middleX else middleZ
                    middle + (shape[it] - middle) * size + push * if (it % 2 == 0) pushX else pushZ
                }
            }
            return null
        }
    }

    private fun average(shape: FloatArray, axis: Int): Float {
        var sum = 0f
        for (k in axis until shape.size step 2) sum += shape[k]
        return sum / (shape.size / 2)
    }

    private fun dress(footprint: Footprint, original: FloatArray, shape: FloatArray, floors: Int, height: Float, kind: PlaceKind?): Building {
        // Mixed up, so neighbours don't get the same colour.
        val pick = (footprint.seed * 48271 ushr 8) and 0xffff
        val corners = shape.size / 2
        val pointed = kind == null && floors <= 2 && corners in 4..6 && isConvex(shape) && abs(areaOf(shape)) < 260f * SCALE * SCALE
        val special = SPECIAL[kind]
        val walls = special?.first ?: Colours.read(footprint.colour) ?: WALLS[pick % WALLS.size]
        val roof = if (special != null) special.second else if (pointed) POINTED_ROOFS[pick / 7 % POINTED_ROOFS.size] else FLAT_ROOFS[pick / 7 % FLAT_ROOFS.size]
        return Building(shape, floors, height, walls, roof, pointed, kind, original)
    }

    private fun isConvex(shape: FloatArray): Boolean {
        val n = shape.size / 2
        val turn = if (areaOf(shape) < 0f) -1f else 1f
        return (0 until n).all { i ->
            val a = i * 2; val b = (i + 1) % n * 2; val c = (i + 2) % n * 2
            turn * ((shape[c] - shape[b]) * (shape[b + 1] - shape[a + 1]) - (shape[b] - shape[a]) * (shape[c + 1] - shape[b + 1])) > -0.5f
        }
    }

    private fun scenery(track: Track, city: City): List<Prop> {
        val props = mutableListOf<Prop>()
        val random = GameRandom(11)
        val town = checkNotNull(track.town)
        val trees = Nearby(8f)
        for ((i, board) in city.boards.withIndex()) if (board.post) trees.add(-1 - i, board.x, board.z)
        // Keeps the view on shops free.
        for ((i, front) in city.fronts.withIndex()) trees.add(-10_000 - i, front.x + front.outX * 3f, front.z + front.outZ * 3f)
        var treeCount = 0

        fun tree(px: Float, pz: Float, onGrass: Boolean) {
            if (treeCount >= MOST_TREES || town.isStreet(px, pz, 1.9f) || town.hitsWall(px, pz)) return
            var free = true
            trees.each(px, pz, 5f) { free = false }
            if (!free) return
            trees.add(treeCount++, px, pz)
            val kind = when (random.nextInt(30)) {
                0 -> PropKind.ICE_CREAM
                1 -> PropKind.CUPCAKE
                in 2..12 -> PropKind.TREE_LIME
                else -> PropKind.TREE_GREEN
            }
            props += Prop(kind, px, if (onGrass) CityGround.FIELD_Y else -0.05f, pz, random.next() * TWO_PI, (if (onGrass) 0.9f else 0.6f) + random.next() * 0.3f)
        }

        for (i in town.gates) props += Prop(PropKind.DONUT_ARCH, track.x[i], 0f, track.z[i], atan2(track.dirX[i], track.dirZ[i]), GATE_SCALE)
        // Street trees at the edge of the pavement, then woods and parks.
        var d = 10f
        while (d < track.length) {
            val i = track.indexAt(d)
            for (side in intArrayOf(-1, 1)) {
                val offset = side * (track.halfWidth + 2.1f)
                tree(track.x[i] + track.dirZ[i] * offset, track.z[i] - track.dirX[i] * offset, false)
            }
            d += 17f
        }
        for (green in city.greens) {
            val many = (abs(areaOf(green)) / 260f).toInt().coerceAtMost(14)
            val x1 = (green.indices step 2).minOf { green[it] }; val x2 = (green.indices step 2).maxOf { green[it] }
            val z1 = (green.indices step 2).minOf { green[it + 1] }; val z2 = (green.indices step 2).maxOf { green[it + 1] }
            repeat(many) {
                val px = x1 + (x2 - x1) * random.next()
                val pz = z1 + (z2 - z1) * random.next()
                if (isInside(green, px, pz)) tree(px, pz, true)
            }
        }
        val reach = (0 until track.count).maxOf { maxOf(abs(track.x[it] - track.middleX), abs(track.z[it] - track.middleZ)) }
        for (k in 0 until 18) {
            val angle = k / 18f * TWO_PI
            val scale = 44f + random.next() * 30f
            val distance = reach * 1.3f + SEE_TOWERS + scale * Tracks.HILL_RADIUS
            props += Prop(PropKind.HILL, track.middleX + sin(angle) * distance, CityGround.FIELD_Y, track.middleZ + cos(angle) * distance, 0f, scale)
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

    private const val GATE_SCALE = 1.5f * HALF_WIDTH / 8.5f

    /** From the middle of the arch to the middle of its leg. The model is 8.6 wide at scale 1. */
    private const val ARCH_LEG = 8.6f * GATE_SCALE

    /** Walls and roof of whole buildings with a purpose. [Landmarks] adds the rest of their looks. */
    private val SPECIAL = mapOf(
        PlaceKind.SCHOOL to (Colours.hex("ffc928") to Colours.hex("e2503f")),
        PlaceKind.WORSHIP to (Colours.hex("f0dcb0") to Colours.hex("e2cb98")),
        PlaceKind.CIVIC to (Colours.hex("a9d4ff") to Colours.hex("f4f2ea")),
        PlaceKind.TRAIN to (Colours.hex("ff9a4a") to Colours.hex("3c3a44")),
        PlaceKind.HEALTH to (Colours.hex("f2fbf6") to Colours.hex("bfe8d2")),
        PlaceKind.SIGHT to (Colours.hex("e0c8ff") to Colours.hex("f4f2ea")),
    )
    private val OWN_HOUSE = setOf(PlaceKind.SCHOOL, PlaceKind.WORSHIP, PlaceKind.TRAIN)
    private val WALLS = listOf("ffe3b0", "ffc9a3", "ffd35c", "ff9f8a", "a9e3d0", "a8d4ff", "f6f0e2", "d9c5ff", "ffb7cf", "c8e68a").map { Colours.hex(it) }
    private val FLAT_ROOFS = listOf("d8d2c8", "c9d3dc", "e6dccb").map { Colours.hex(it) }
    private val POINTED_ROOFS = listOf("e0533a", "d9743a", "b8503f", "4f7fc4").map { Colours.hex(it) }
}

/** One street at a crossing, seen from its middle at x, z. */
internal class Arm(val name: String?, val x: Float, val z: Float, val dirX: Float, val dirZ: Float)

internal class Crossing(val x: Float, val z: Float, val arms: List<Arm>)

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
