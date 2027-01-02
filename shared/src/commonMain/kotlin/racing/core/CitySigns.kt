package racing.core

import kotlin.math.abs
import kotlin.math.sqrt

/** Puts up everything the map knows in words: street names at the crossings, and names of shops, schools and houses on their walls. */
internal class CitySigns(
    private val map: StreetMap, private val track: Track, private val streets: List<TownStreet>,
    private val crossings: List<Crossing>, private val buildings: List<Building>,
) {
    private val town = checkNotNull(track.town)
    private val scale = CityTracks.SCALE
    private val out = mutableListOf<Board>()
    private val streetGrid = Nearby(40f).also { for ((i, s) in streets.withIndex()) it.add(i, s.x1, s.z1, s.x2, s.z2) }
    private val originals = Nearby(40f).also { for ((i, b) in buildings.withIndex()) it.addShape(i, b.original) }

    val boards: List<Board>
    val fronts = mutableListOf<Front>()

    init {
        streetNames()
        places()
        houseNumbers()
        boards = out
    }

    private fun Nearby.addShape(thing: Int, shape: FloatArray) {
        for (k in shape.indices step 2) add(thing, shape[k], shape[k + 1], shape[(k + 2) % shape.size], shape[(k + 3) % shape.size])
    }

    private fun toLap(x: Float, z: Float): Float {
        var best = Float.MAX_VALUE
        for (i in 0 until track.count step 4) best = minOf(best, (x - track.x[i]) * (x - track.x[i]) + (z - track.z[i]) * (z - track.z[i]))
        return sqrt(best)
    }

    private fun isFree(x: Float, z: Float, reach: Float) = out.none { abs(it.x - x) < reach && abs(it.z - z) < reach && it.post }

    /** On a corner of each crossing, along the street it names, so drivers see it before they turn. */
    private fun streetNames() {
        for (c in crossings.sortedBy { toLap(it.x, it.z) }) {
            if (out.size >= MOST_STREET_SIGNS) break
            for (name in c.arms.mapNotNull { it.name }.distinct()) {
                // Wide streets cross in more than one place.
                if (out.any { it.text == name && abs(it.x - c.x) < 40f && abs(it.z - c.z) < 40f }) continue
                val spots = c.arms.filter { it.name == name }.flatMap { arm -> listOf(1f, -1f).flatMap { side -> (8..24 step 2).map { Triple(arm, side, it.toFloat()) } } }
                val spot = spots.sortedBy { it.third }.firstOrNull { (arm, side, away) ->
                    val (x, z) = corner(arm, side, away)
                    // Both ends must be off all streets.
                    val end = STREET_SIGN / 2 - 0.4f
                    !town.isStreet(x + arm.dirX * end, z + arm.dirZ * end, 0.5f) && !town.isStreet(x - arm.dirX * end, z - arm.dirZ * end, 0.5f) &&
                        !town.hitsWall(x, z, 0.5f) && isFree(x, z, STREET_SIGN)
                } ?: continue
                val (arm, side, away) = spot
                val (x, z) = corner(arm, side, away)
                out += Board(BoardKind.STREET, name, null, x, 3.9f, z, arm.dirZ, -arm.dirX, STREET_SIGN, STREET_SIGN / BOARD_SHAPE, twoSided = true, post = true)
            }
        }
    }

    private fun corner(arm: Arm, side: Float, away: Float): Pair<Float, Float> {
        // Streets on the lap are the widest, so this is always beside the street.
        val beside = (streetNear(arm.x + arm.dirX * 6f, arm.z + arm.dirZ * 6f)?.halfWidth ?: 7.5f) + 1.3f
        return arm.x + arm.dirX * away + arm.dirZ * side * beside to arm.z + arm.dirZ * away - arm.dirX * side * beside
    }

    private fun streetNear(x: Float, z: Float, reach: Float = 60f): TownStreet? {
        var best: TownStreet? = null
        var closest = reach
        streetGrid.each(x, z, reach) { i ->
            val s = streets[i]
            val d = distanceToLine(x, z, s.x1, s.z1, s.x2, s.z2)
            if (d < closest) { closest = d; best = s }
        }
        return best
    }

    private fun places() {
        val near = map.places.map { it to toLap(it.x * scale, it.z * scale) }.filter { it.second < SEE_PLACES }.sortedBy { it.second }
        var names = 0
        for ((place, _) in near) {
            if (names >= MOST_PLACES) break
            if (if (place.kind == PlaceKind.PARK) inTheOpen(place) else onWall(place) || place.kind in OPEN && inTheOpen(place)) names++
        }
    }

    private fun buildingAt(x: Float, z: Float, reach: Float): Int {
        var best = -1
        var closest = reach
        originals.each(x, z, 60f) { i ->
            val d = distanceTo(buildings[i].original, x, z)
            if (d < closest) { closest = d; best = i }
        }
        return best
    }

    /** A wall of a building that faces a street, and the place along it closest to [x], [z]. */
    private class Spot(val x: Float, val z: Float, val outX: Float, val outZ: Float, val width: Float)

    private fun wallSpots(building: Building, x: Float, z: Float, wide: Float): List<Spot> {
        val s = building.outline
        val turn = if (areaOf(s) > 0f) 1f else -1f
        // The building may have moved a little.
        val px = x + middle(s, 0) - middle(building.original, 0)
        val pz = z + middle(s, 1) - middle(building.original, 1)
        val spots = mutableListOf<Pair<Float, Spot>>()
        for (k in s.indices step 2) {
            val ax = s[k]; val az = s[k + 1]
            val dx = s[(k + 2) % s.size] - ax
            val dz = s[(k + 3) % s.size] - az
            val length = sqrt(dx * dx + dz * dz)
            if (length < 3.4f) continue
            val outX = -dz / length * turn
            val outZ = dx / length * turn
            val width = minOf(wide, length * 0.92f)
            val room = (width / 2 + 0.1f) / length
            val t = (((px - ax) * dx + (pz - az) * dz) / (length * length)).coerceIn(minOf(room, 0.5f), maxOf(1 - room, 0.5f))
            val mx = ax + dx * t
            val mz = az + dz * t
            if (town.hitsWall(mx + outX * 1.2f, mz + outZ * 1.2f, 0.9f)) continue
            val street = streetNear(mx + outX * 3f, mz + outZ * 3f) ?: continue
            val toStreet = distanceToLine(mx, mz, street.x1, street.z1, street.x2, street.z2)
            // The wall must look at the street, not stand square to it.
            val sx = street.x2 - street.x1; val sz = street.z2 - street.z1
            val square = abs(outX * sx + outZ * sz) / sqrt(sx * sx + sz * sz)
            val from = sqrt((mx - px) * (mx - px) + (mz - pz) * (mz - pz))
            spots += toStreet + square * 14f + from * 0.5f - (if (street.onLap) 6f else 0f) to Spot(mx, mz, outX, outZ, width)
        }
        return spots.sortedBy { it.first }.map { it.second }
    }

    private fun middle(shape: FloatArray, axis: Int): Float {
        var sum = 0f
        for (k in axis until shape.size step 2) sum += shape[k]
        return sum / (shape.size / 2)
    }

    private fun onWall(place: Place): Boolean {
        val x = place.x * scale
        val z = place.z * scale
        val building = buildings[buildingAt(x, z, 14f).also { if (it < 0) return false }]
        val spots = wallSpots(building, x, z, if (place.kind in OPEN) 11f else 8.5f).take(4)
        // With many shops in one building, some names are higher up.
        for (row in 0..1) for (spot in spots) {
            val height = spot.width / BOARD_SHAPE
            val isWhole = building.kind == place.kind && fronts.none { it.building === building && it.isWhole }
            val porch = row == 0 && place.kind in PORCH && spot.width > 5f
            // Above the door.
            val low = when {
                porch -> LINTEL + height / 2
                isWhole -> maxOf(3.9f, minOf(5.5f, building.height - height / 2 - 0.2f))
                else -> maxOf(2.6f, minOf(3.9f, building.height - height / 2 - 0.2f))
            }
            val y = low + row * 5.2f
            if (row > 0 && y + height / 2 > building.height) continue
            val off = if (porch) PORCH_DEEP + 0.15f else 0.15f
            val bx = spot.x + spot.outX * off
            val bz = spot.z + spot.outZ * off
            if (out.any { overlaps(it, bx, y, bz, spot.width, height) }) continue
            out += Board(BoardKind.NAME, place.name, place.kind, bx, y, bz, spot.outX, spot.outZ, spot.width, height, twoSided = false, post = false)
            if (row == 0) fronts += Front(place.kind, place.icon, building, spot.x, spot.z, spot.outX, spot.outZ, spot.width, y - height / 2, y + height / 2, isWhole)
            if (row > 0 || !Landmarks.hasModel(place.icon) && !isWhole && !porch) picture(place, building, spot, y + height / 2)
            return true
        }
        return false
    }

    private fun overlaps(b: Board, x: Float, y: Float, z: Float, width: Float, height: Float): Boolean {
        val dx = b.x - x; val dz = b.z - z
        return abs(b.y - y) < (b.height + height) / 2 && sqrt(dx * dx + dz * dz) < (b.width + width) / 2 + 0.3f
    }

    /** A picture on an arm over the pavement, so drivers see from far away what is there. */
    private fun picture(place: Place, building: Building, spot: Spot, above: Float) {
        val size = if (place.kind in OPEN) 3.2f else 2.5f
        val y = above + size / 2 + 0.3f
        if (y + size / 2 > building.height + 2.5f) return
        val x = spot.x + spot.outX * (size / 2 + 0.25f)
        val z = spot.z + spot.outZ * (size / 2 + 0.25f)
        if (out.any { it.kind == BoardKind.PICTURE && overlaps(it, x, y, z, 3f, size) }) return
        out += Board(BoardKind.PICTURE, place.icon, place.kind, x, y, z, spot.outZ, -spot.outX, size, size, twoSided = true, post = false)
    }

    /** A sign on a post at the closest street. */
    private fun inTheOpen(place: Place): Boolean {
        val x = place.x * scale
        val z = place.z * scale
        val s = streetNear(x, z, 90f) ?: return false
        val dx = s.x2 - s.x1; val dz = s.z2 - s.z1
        val size = dx * dx + dz * dz
        val length = sqrt(size)
        val side = if ((x - s.x1) * dz - (z - s.z1) * dx < 0f) -1f else 1f
        val start = ((x - s.x1) * dx + (z - s.z1) * dz) / size
        for (shift in floatArrayOf(0f, 8f, -8f, 16f, -16f)) {
            val t = (start + shift / length).coerceIn(0f, 1f)
            val px = s.x1 + dx * t + dz / length * side * (s.halfWidth + 2f)
            val pz = s.z1 + dz * t - dx / length * side * (s.halfWidth + 2f)
            val end = 3.2f / length
            if (town.isStreet(px + dx * end, pz + dz * end, 0.3f) || town.isStreet(px - dx * end, pz - dz * end, 0.3f) || town.hitsWall(px, pz, 0.6f) || !isFree(px, pz, 7f)) continue
            out += Board(BoardKind.NAME, place.name, place.kind, px, 3.4f, pz, -dz / length * side, dx / length * side, 7f, 7f / BOARD_SHAPE, twoSided = true, post = true)
            out += Board(BoardKind.PICTURE, place.icon, place.kind, px, 5.9f, pz, dx / length, dz / length, 2.8f, 2.8f, twoSided = true, post = false)
            return true
        }
        return false
    }

    /** The space that names, awnings and giant food take in front of the walls, seen from above. */
    fun shopFronts(): List<FloatArray> = out.filter { it.kind == BoardKind.NAME }.map { b ->
        val near = if (b.post) -2f else -1f
        val far = if (b.post) 2f else FRONT_DEEP
        val half = b.width / 2 + 0.8f
        floatArrayOf(
            b.x + b.faceZ * half + b.faceX * near, b.z - b.faceX * half + b.faceZ * near, b.x - b.faceZ * half + b.faceX * near, b.z + b.faceX * half + b.faceZ * near,
            b.x - b.faceZ * half + b.faceX * far, b.z + b.faceX * half + b.faceZ * far, b.x + b.faceZ * half + b.faceX * far, b.z - b.faceX * half + b.faceZ * far,
        )
    }

    private fun houseNumbers() {
        val near = map.houseNumbers.map { it to toLap(it.x * scale, it.z * scale) }.filter { it.second < 90f }.sortedBy { it.second }
        for ((number, _) in near.take(MOST_NUMBERS)) {
            val x = number.x * scale
            val z = number.z * scale
            val i = buildingAt(x, z, 6f)
            if (i < 0 || number.text.length > 5) continue
            val spot = wallSpots(buildings[i], x, z, 1.5f).firstOrNull() ?: continue
            val bx = spot.x + spot.outX * 0.15f
            val bz = spot.z + spot.outZ * 0.15f
            if (out.any { overlaps(it, bx, 2f, bz, 1.5f, 1.5f) }) continue
            out += Board(BoardKind.HOUSE_NUMBER, number.text, null, bx, 1.9f, bz, spot.outX, spot.outZ, 1.5f, 1.5f, twoSided = false, post = false)
        }
    }

    companion object {
        /** Names are on boards this many times as wide as high. */
        const val BOARD_SHAPE = 4.5f

        /** Banks, town halls and museums have columns, with the name on top of them. */
        internal val PORCH = setOf(PlaceKind.MONEY, PlaceKind.CIVIC, PlaceKind.SIGHT)
        internal const val PORCH_DEEP = 1.7f
        internal const val LINTEL = 3.6f
        private const val STREET_SIGN = 6.2f
        private const val FRONT_DEEP = 4f
        private const val SEE_PLACES = 110f
        private const val MOST_STREET_SIGNS = 70
        private const val MOST_PLACES = 90
        private const val MOST_NUMBERS = 120

        /** Places that have a sign even where the map shows no building. */
        private val OPEN = setOf(PlaceKind.PARK, PlaceKind.SCHOOL, PlaceKind.TRAIN, PlaceKind.WORSHIP, PlaceKind.CIVIC)
    }
}
