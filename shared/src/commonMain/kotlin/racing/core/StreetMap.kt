package racing.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** A straight piece of street from the map, in real metres. Pieces that meet share a node. */
class Street(val name: String?, val kind: String, val from: Int, val to: Int, val x1: Float, val z1: Float, val x2: Float, val z2: Float) {
    /** A big road around the neighborhood. */
    val isFast: Boolean get() = kind == "trunk"
}

/** A building from the map: its outline in real metres, and what the map says about its looks, if anything. */
class Footprint(val outline: FloatArray, val height: Float?, val colour: String?, val seed: Int)

class HouseNumber(val text: String, val x: Float, val z: Float)

/** A square of the map at zoom level 14, about 2 km wide. */
data class MapTile(val x: Int, val y: Int)

/**
 * Real streets, buildings and water around one place, from OpenStreetMap (© OpenStreetMap contributors, ODbL).
 * The place is at 0, 0. North is +z and west is +x, because in this game left of +z is +x. Otherwise the city would be mirrored.
 */
class StreetMap(
    val streets: List<Street>,
    val buildings: List<Footprint>,
    val water: List<FloatArray>,
    /** Parks, lawns, sports fields and woods. */
    val greens: List<FloatArray> = emptyList(),
    /** Railway tracks, each as one line. */
    val rails: List<FloatArray> = emptyList(),
    val places: List<Place> = emptyList(),
    val houseNumbers: List<HouseNumber> = emptyList(),
) {
    companion object {
        const val ZOOM = 14

        /** How far around the place to look, in metres. */
        private const val RADIUS = 900f

        /** Streets to draw. Motorways, foot paths, parking lanes and so on are left out. A race uses all but [Street.isFast]. */
        private val STREETS = setOf("trunk", "primary", "secondary", "tertiary", "minor")
        private val GREENS = mapOf("landcover" to setOf("grass", "wood"), "landuse" to setOf("pitch", "playground", "cemetery", "recreation_ground"), "park" to null)
        private const val UNITS = 4096
        private const val EARTH = 40_075_016.686
        private const val METRES_PER_FLOOR = 3.66f

        /** The map server writes this height when it knows nothing. */
        private const val UNKNOWN_HEIGHT = 5f

        /** Points this close, in metres, are the same crossing. The map rounds to about half a metre. */
        private const val SAME = 1.1f
        private const val MOST_CORNERS = 400

        /** Rarely are there two of these next to each other, even when the names differ. */
        private val ONE_AROUND = setOf(PlaceKind.TRAIN, PlaceKind.WORSHIP, PlaceKind.PARK, PlaceKind.SCHOOL)

        private fun column(longitude: Double) = (longitude + 180) / 360 * (1 shl ZOOM)
        private fun row(latitude: Double): Double {
            val a = latitude * PI / 180
            return (1 - ln(tan(a) + 1 / cos(a)) / PI) / 2 * (1 shl ZOOM)
        }

        private fun metresPerTile(latitude: Double) = EARTH * cos(latitude * PI / 180) / (1 shl ZOOM)

        /** The squares of the map that a race around this place needs: 1 to 4 of them. */
        fun tilesAround(latitude: Double, longitude: Double): List<MapTile> {
            val reach = RADIUS / metresPerTile(latitude)
            val x = column(longitude)
            val y = row(latitude)
            val last = (1 shl ZOOM) - 1
            return (floor(y - reach).toInt()..floor(y + reach).toInt()).filter { it in 0..last }.flatMap { ty ->
                (floor(x - reach).toInt()..floor(x + reach).toInt()).map { tx -> MapTile(tx and last, ty) }
            }
        }

        /**
         * Reads map tiles in the OpenMapTiles layout, as OpenFreeMap and others serve them.
         * [places] are tiles of the same squares with more names of shops and so on, as [shortenPlaces] leaves them.
         * Throws [IllegalArgumentException] when one of them isn't a map.
         */
        fun read(tiles: Map<MapTile, ByteArray>, latitude: Double, longitude: Double, places: Map<MapTile, ByteArray> = emptyMap()): StreetMap {
            val size = metresPerTile(latitude)
            val pieces = Pieces()
            val buildings = mutableListOf<Footprint>()
            val water = mutableListOf<FloatArray>()
            val names = mutableListOf<Pair<String, FloatArray>>()
            val greens = mutableListOf<FloatArray>()
            val rails = mutableListOf<FloatArray>()
            val found = mutableListOf<Place>()
            val around = Nearby(60f)
            val numbers = mutableListOf<HouseNumber>()
            for ((tile, bytes) in tiles) {
                val layers = readTile(BytesInMemory(bytes), setOf("transportation", "transportation_name", "building", "water", "poi", "housenumber") + GREENS.keys)
                val left = tile.x - column(longitude)
                val top = tile.y - row(latitude)
                fun metres(shape: FloatArray) = FloatArray(shape.size) { k ->
                    (-((if (k % 2 == 0) left else top) + shape[k].toDouble() / UNITS) * size).toFloat()
                }
                for (road in layers["transportation"].orEmpty()) {
                    val kind = road.text("class") ?: continue
                    if (kind == "rail" && road.text("brunnel") != "tunnel") for (line in road.parts) {
                        val rail = metres(line)
                        if (rail.indices.step(2).any { isNear(rail[it], rail[it + 1]) }) rails += rail
                    }
                    if (kind !in STREETS) continue
                    for (line in road.parts) for (k in 2 until line.size step 2) {
                        // Neighbouring tiles overlap a little, so each keeps only its own part.
                        val cut = cutToTile(line[k - 2], line[k - 1], line[k], line[k + 1]) ?: continue
                        pieces.add(metres(cut), kind, bridge = road.text("brunnel") != null)
                    }
                }
                for (name in layers["transportation_name"].orEmpty()) {
                    val text = name.text("name") ?: continue
                    for (line in name.parts) names += text to metres(line)
                }
                for (building in layers["building"].orEmpty()) {
                    // Drawn in more detail by other shapes at the same place.
                    if (building.isTrue("hide_3d")) continue
                    for (ring in building.parts) {
                        // Outlines go one way and courtyards the other.
                        if (ring.size < 6 || areaOf(ring) >= 0f) continue
                        val outline = ownPart(ring) ?: continue
                        val shape = metres(outline)
                        if (shape.indices.step(2).none { isNear(shape[it], shape[it + 1]) }) continue
                        val height = building.number("render_height")?.takeIf { it > 1f && it != UNKNOWN_HEIGHT }
                        val seed = (tile.x * UNITS + outline[0].roundToInt()) * 31 + (tile.y * UNITS + outline[1].roundToInt()) * 17
                        buildings += Footprint(shape, height, building.text("colour"), seed and 0x7fffffff)
                    }
                }
                for (lake in layers["water"].orEmpty()) for (ring in lake.parts) {
                    if (ring.size in 6..MOST_CORNERS * 2 && areaOf(ring) < 0f) water += metres(ring)
                }
                for ((layer, kinds) in GREENS) for (green in layers[layer].orEmpty()) {
                    if (kinds != null && green.text("class") !in kinds) continue
                    for (ring in green.parts) if (ring.size in 6..MOST_CORNERS * 2 && areaOf(ring) < 0f) {
                        val shape = metres(ring)
                        if (shape.indices.step(2).any { isNear(shape[it], shape[it + 1]) }) greens += shape
                    }
                }
                for (number in layers["housenumber"].orEmpty()) for (at in number.parts) {
                    if (at[0] !in 0f..UNITS - 0.1f || at[1] !in 0f..UNITS - 0.1f) continue
                    val (x, z) = metres(floatArrayOf(at[0], at[1])).toList()
                    if (isNear(x, z)) numbers += HouseNumber(number.text("housenumber")?.trim()?.ifEmpty { null } ?: continue, x, z)
                }
                val named = mutableListOf<Place>()
                for (poi in layers["poi"].orEmpty()) {
                    val at = poi.parts.firstOrNull() ?: continue
                    if (at[0] !in 0f..UNITS - 0.1f || at[1] !in 0f..UNITS - 0.1f) continue
                    val (x, z) = metres(floatArrayOf(at[0], at[1])).toList()
                    val category = listOfNotNull(poi.text("subclass"), poi.text("class")).joinToString("_")
                    named += PlaceKinds.read(poi.text("name") ?: continue, category, x, z) ?: continue
                }
                // The same shop is often there twice, a few metres apart.
                val more = places[tile]?.let { readPlaces(it, ::metres, ::isNear) }.orEmpty()
                for (new in named + more) if (isNear(new.x, new.z)) {
                    var isNew = true
                    around.each(new.x, new.z, 60f) { if (isSame(found[it], new)) isNew = false }
                    if (!isNew) continue
                    around.add(found.size, new.x, new.z)
                    found += new
                }
            }
            return StreetMap(pieces.join(names), buildings, water, greens, rails, found, numbers)
        }

        private fun isSame(a: Place, b: Place): Boolean {
            val close = abs(a.x - b.x) < 60f && abs(a.z - b.z) < 60f
            return close && (a.name.contains(b.name, ignoreCase = true) || b.name.contains(a.name, ignoreCase = true) || a.kind == b.kind && a.kind in ONE_AROUND)
        }

        private fun isNear(x: Float, z: Float) = abs(x) < RADIUS && abs(z) < RADIUS

        /** The part of a line that is inside its tile, or null. */
        private fun cutToTile(x1: Float, y1: Float, x2: Float, y2: Float): FloatArray? {
            var from = 0f
            var to = 1f
            for ((start, change) in listOf(x1 to x2 - x1, y1 to y2 - y1)) {
                if (change == 0f) {
                    if (start < 0f || start > UNITS) return null
                    continue
                }
                val a = -start / change
                val b = (UNITS - start) / change
                from = maxOf(from, minOf(a, b))
                to = minOf(to, maxOf(a, b))
            }
            if (from >= to) return null
            return floatArrayOf(x1 + (x2 - x1) * from, y1 + (y2 - y1) * from, x1 + (x2 - x1) * to, y1 + (y2 - y1) * to)
        }

        /** A building on the edge is in two tiles. The tile with its middle keeps it, and big ones are cut at the edge. */
        private fun ownPart(ring: FloatArray): FloatArray? {
            val n = ring.size / 2
            val inside = (0 until ring.size).all { ring[it] in 0f..UNITS.toFloat() }
            if (inside) return ring
            val whole = (0 until ring.size).all { ring[it] > -60f && ring[it] < UNITS + 60f }
            if (whole) {
                val middleX = (0 until n).sumOf { ring[it * 2].toDouble() } / n
                val middleY = (0 until n).sumOf { ring[it * 2 + 1].toDouble() } / n
                return ring.takeIf { middleX >= 0 && middleX < UNITS && middleY >= 0 && middleY < UNITS }
            }
            var shape = ring.toList()
            for (axis in 0..1) for (high in listOf(false, true)) {
                val edge = if (high) UNITS.toFloat() else 0f
                fun isIn(v: Float) = if (high) v <= edge else v >= edge
                val cut = mutableListOf<Float>()
                for (i in 0 until shape.size / 2) {
                    val j = (i + 1) % (shape.size / 2)
                    val a = shape[i * 2 + axis]
                    val b = shape[j * 2 + axis]
                    if (isIn(a)) { cut += shape[i * 2]; cut += shape[i * 2 + 1] }
                    if (isIn(a) != isIn(b)) {
                        val t = (edge - a) / (b - a)
                        cut += shape[i * 2] + (shape[j * 2] - shape[i * 2]) * t
                        cut += shape[i * 2 + 1] + (shape[j * 2 + 1] - shape[i * 2 + 1]) * t
                    }
                }
                shape = cut
                if (shape.size < 6) return null
            }
            return shape.toFloatArray()
        }

        /** Floors for a building. When the map doesn't know, a guess from its size. The same building always gets the same. */
        internal fun floorsOf(building: Footprint): Int {
            building.height?.let { return (it / METRES_PER_FLOOR).roundToInt().coerceIn(1, 90) }
            val area = abs(areaOf(building.outline))
            val pick = building.seed / 3
            return when {
                area < 45f -> 1
                area < 170f -> 1 + pick % 2
                area < 300f -> 2 + pick % 3
                else -> 3 + pick % 3
            }
        }
    }

    /**
     * Loose lines from the map. The tiles don't say which streets meet, and leave out points on straight lines, even
     * crossings. So this looks for places where lines touch or cross, and joins them there.
     */
    private class Pieces {
        private class Line(val a: Int, val b: Int, val kind: String, val bridge: Boolean) {
            val cuts = mutableListOf<Int>()
        }

        private val xs = mutableListOf<Float>()
        private val zs = mutableListOf<Float>()
        private val places = Nearby(20f)
        private val lines = mutableListOf<Line>()

        private fun node(x: Float, z: Float): Int {
            var found = -1
            var best = SAME
            places.each(x, z, SAME) { i ->
                val d = sqrt((xs[i] - x) * (xs[i] - x) + (zs[i] - z) * (zs[i] - z))
                if (d < best) { best = d; found = i }
            }
            if (found >= 0) return found
            xs += x
            zs += z
            places.add(xs.size - 1, x, z)
            return xs.size - 1
        }

        fun add(piece: FloatArray, kind: String, bridge: Boolean) {
            if (!isNear(piece[0], piece[1]) && !isNear(piece[2], piece[3])) return
            val a = node(piece[0], piece[1])
            val b = node(piece[2], piece[3])
            if (a != b) lines += Line(a, b, kind, bridge)
        }

        fun join(names: List<Pair<String, FloatArray>>): List<Street> {
            val grid = Nearby(40f)
            for ((i, line) in lines.withIndex()) grid.add(i, xs[line.a], zs[line.a], xs[line.b], zs[line.b])
            for ((i, line) in lines.withIndex()) grid.each(xs[line.a], zs[line.a], xs[line.b], zs[line.b], 0f) { j ->
                if (j > i) cross(line, lines[j])
            }
            for (i in xs.indices) grid.each(xs[i], zs[i], SAME) { k ->
                val line = lines[k]
                if (i != line.a && i != line.b && distanceToLine(xs[i], zs[i], xs[line.a], zs[line.a], xs[line.b], zs[line.b]) < SAME) line.cuts += i
            }

            val nameGrid = Nearby(40f)
            val nameLines = mutableListOf<Pair<String, FloatArray>>()
            for ((name, line) in names) for (k in 2 until line.size step 2) {
                nameLines += name to floatArrayOf(line[k - 2], line[k - 1], line[k], line[k + 1])
                nameGrid.add(nameLines.size - 1, line[k - 2], line[k - 1], line[k], line[k + 1])
            }

            val streets = mutableListOf<Street>()
            val seen = HashSet<Pair<Int, Int>>()
            for (line in lines) {
                val dx = xs[line.b] - xs[line.a]
                val dz = zs[line.b] - zs[line.a]
                val stops = (line.cuts + line.a + line.b).distinct().sortedBy { (xs[it] - xs[line.a]) * dx + (zs[it] - zs[line.a]) * dz }
                for ((from, to) in stops.zipWithNext()) {
                    if (!seen.add(minOf(from, to) to maxOf(from, to))) continue
                    val middleX = (xs[from] + xs[to]) / 2
                    val middleZ = (zs[from] + zs[to]) / 2
                    var name: String? = null
                    var best = 2.5f
                    nameGrid.each(middleX, middleZ, best) { k ->
                        val (text, at) = nameLines[k]
                        val d = distanceToLine(middleX, middleZ, at[0], at[1], at[2], at[3])
                        if (d < best) { best = d; name = text }
                    }
                    streets += Street(name, line.kind, from, to, xs[from], zs[from], xs[to], zs[to])
                }
            }
            return streets
        }

        private fun cross(p: Line, q: Line) {
            // Bridges and tunnels pass other streets without meeting them.
            if (p.bridge || q.bridge || p.a == q.a || p.a == q.b || p.b == q.a || p.b == q.b) return
            val px = xs[p.b] - xs[p.a]; val pz = zs[p.b] - zs[p.a]
            val qx = xs[q.b] - xs[q.a]; val qz = zs[q.b] - zs[q.a]
            val turn = px * qz - pz * qx
            if (abs(turn) < 1e-3f) return
            val dx = xs[q.a] - xs[p.a]; val dz = zs[q.a] - zs[p.a]
            val t = (dx * qz - dz * qx) / turn
            val u = (dx * pz - dz * px) / turn
            if (t !in 0f..1f || u !in 0f..1f) return
            val node = node(xs[p.a] + px * t, zs[p.a] + pz * t)
            p.cuts += node
            q.cuts += node
        }
    }
}
