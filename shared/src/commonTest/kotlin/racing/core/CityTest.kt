package racing.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CityTest {
    /** In the middle of the edge between two map tiles, so each of them has half of the town. */
    private val latitude = 10.01
    private val longitude = 9000.0 / 16384 * 360 - 180
    private val tiles = StreetMap.tilesAround(latitude, longitude)
    private val town = StreetMap.read(tiles.associateWith(::drawTown), latitude, longitude)

    /** A made-up town around the corner of four squares: streets every 110 metres, with houses close along them. */
    private fun drawTown(tile: MapTile): ByteArray {
        val middleX = (9000 - tile.x) * 4096
        val middleY = ((tiles.minOf { it.y } + 1) - tile.y) * 4096 + if (tiles.maxOf { it.y } == tiles.minOf { it.y }) -2048 else 0
        val gap = 190
        val size = 9
        fun x(i: Double) = (middleX + (i - size / 2) * gap).toInt()
        fun y(j: Double) = (middleY - (j - size / 2) * gap).toInt()
        val streets = mutableListOf<Drawn>()
        val names = mutableListOf<Drawn>()
        for (line in 0 until size) for (north in listOf(false, true)) {
            // One long line for each street. Crossings are not marked, like on the real map.
            val at = line.toDouble()
            val end = size - 1.0
            val shape = if (north) listOf(x(at), y(0.0), x(at), y(end)) else listOf(x(0.0), y(at), x(end), y(at))
            streets += Drawn(shape, closed = false, mapOf("class" to "minor"))
            names += Drawn(shape, closed = false, mapOf("name" to if (north) "North $line" else "East $line"))
        }
        val houses = mutableListOf<Drawn>()
        for (i in 0 until size - 1) for (j in 0 until size - 1) for (house in 0 until 4) {
            val left = i + 0.07 + 0.22 * house
            val outline = listOf(x(left), y(j + 0.2), x(left + 0.16), y(j + 0.2), x(left + 0.16), y(j + 0.05), x(left), y(j + 0.05))
            houses += Drawn(outline, closed = true, mapOf("render_height" to (1 + house * 2) * 4, "colour" to "#ff0000"))
        }
        // Real tiles end a little outside their own square.
        fun seen(d: Drawn) = !d.closed || d.shape.indices.all { d.shape[it] in -64..4160 }
        return TileWriter().apply {
            layer("transportation", streets)
            layer("transportation_name", names)
            layer("building", houses.filter(::seen))
        }.toBytes()
    }

    private val routes = CityTracks.routes(town)

    @Test
    fun theMapIsNotMirrored() {
        // North is +z. West is +x, which is left of +z.
        val west = town.streets.first { it.name == "North 0" }
        val east = town.streets.first { it.name == "North 8" }
        assertTrue(west.x1 > east.x1 + 800f)
        val south = town.streets.first { it.name == "East 0" }
        val north = town.streets.first { it.name == "East 8" }
        assertTrue(north.z1 > south.z1 + 800f)
    }

    @Test
    fun streetsMeetAtCrossingsAndAcrossTiles() {
        assertTrue(tiles.size > 1)
        val meeting = town.streets.flatMap { listOf(it.from, it.to) }.groupingBy { it }.eachCount()
        // Inside the town 7 x 7 crossings have four arms. A cut at the edge of a tile only has two.
        assertEquals(49, meeting.values.count { it == 4 })
        assertEquals(0, meeting.values.count { it == 1 })
    }

    @Test
    fun housesOnTheEdgeOfATileAreThereOnce() {
        assertEquals(8 * 8 * 4, town.buildings.size)
    }

    @Test
    fun aTownGivesRacesThatCanBeDriven() {
        assertTrue(routes.size >= 2)
        for (route in routes) {
            val track = route.layout.track
            assertTrue(track.length in 1200f..3000f, "Length ${track.length}")
            for (i in 0 until track.count) {
                assertTrue(abs(track.curvature(i)) * track.halfWidth < 0.5f, "Turn too tight at $i")
                assertTrue(track.limit(i) >= track.halfWidth, "No room at $i")
                for (j in 0 until track.count) {
                    if (minOf(abs(i - j), track.count - abs(i - j)) * track.step < 90f) continue
                    val dx = track.x[i] - track.x[j]
                    val dz = track.z[i] - track.z[j]
                    assertTrue(sqrt(dx * dx + dz * dz) > track.halfWidth * 2 + 15f, "Road touches itself")
                }
            }
        }
    }

    @Test
    fun nothingStandsWhereKartsDrive() {
        val layout = routes.first().layout
        val city = assertNotNull(layout.city)
        val track = layout.track
        assertTrue(city.buildings.size > 30, "Only ${city.buildings.size} buildings")
        for (i in 0 until track.count) {
            for (building in city.buildings) assertTrue(distanceTo(building.outline, track.x[i], track.z[i]) >= track.limit(i) + 1.9f, "Building too close at $i")
            for (prop in layout.props) {
                if (prop.kind == PropKind.DONUT_ARCH || prop.kind == PropKind.CLOUD) continue
                val dx = prop.x - track.x[i]
                val dz = prop.z - track.z[i]
                val reach = if (prop.kind == PropKind.HILL) prop.scale * Tracks.HILL_RADIUS else 1f
                assertTrue(sqrt(dx * dx + dz * dz) > track.limit(i) + reach, "${prop.kind} in the way at $i")
            }
        }
    }

    @Test
    fun theSameStreetsGiveTheSameRace() {
        val again = CityTracks.routes(StreetMap.read(tiles.associateWith(::drawTown), latitude, longitude)).first().layout
        assertEquals(routes.first().layout.track.x.toList(), again.track.x.toList())
        assertEquals(routes.first().layout.props.size, again.props.size)
    }

    @Test
    fun computerDriversFinish() {
        val race = Race(routes.first().layout.track, seed = 3, playerIds = emptySet())
        var seconds = 0f
        while (race.phase != Phase.FINISHED && seconds < 420f) {
            race.step()
            race.events.clear()
            seconds += Race.STEP
        }
        assertEquals(Phase.FINISHED, race.phase)
    }

    @Test
    fun itKnowsTheStreetAndTheLooksFromTheMap() {
        val city = assertNotNull(routes.first().layout.city)
        val name = assertNotNull(city.streetAt(0))
        assertTrue(name.startsWith("North") || name.startsWith("East"))
        assertTrue(city.buildings.all { it.walls[0] > 0.9f && it.walls[1] < 0.01f })
        assertTrue(city.buildings.any { it.floors == 8 })
    }

    @Test
    fun wallsAndRoofsFaceOutwards() {
        for (block in CityGeometry(assertNotNull(routes.first().layout.city)).blocks) for (k in block.indices.indices step 3) {
            val (a, b, c) = (0..2).map { block.indices[k + it] * 3 }
            val p = block.positions
            val u = FloatArray(3) { p[b + it] - p[a + it] }
            val v = FloatArray(3) { p[c + it] - p[a + it] }
            val facing = (u[1] * v[2] - u[2] * v[1]) * block.normals[a] + (u[2] * v[0] - u[0] * v[2]) * block.normals[a + 1] + (u[0] * v[1] - u[1] * v[0]) * block.normals[a + 2]
            assertTrue(facing > 0f)
        }
    }

    @Test
    fun aPlaceWithoutStreetsGivesNoRace() {
        assertTrue(CityTracks.routes(StreetMap.read(mapOf(tiles.first() to ByteArray(0)), latitude, longitude)).isEmpty())
        assertFailsWith<IllegalArgumentException> { StreetMap.read(mapOf(tiles.first() to "<html>busy</html>".encodeToByteArray()), latitude, longitude) }
    }

    @Test
    fun anyOutlineBecomesTriangles() {
        // An L, in both directions.
        val shape = floatArrayOf(0f, 0f, 4f, 0f, 4f, 2f, 2f, 2f, 2f, 5f, 0f, 5f)
        val turned = FloatArray(shape.size) { shape[shape.size - 2 - it / 2 * 2 + it % 2] }
        for (s in listOf(shape, turned)) {
            val t = triangles(s)
            val area = t.indices.step(3).sumOf { k ->
                abs(areaOf(FloatArray(6) { s[t[k + it / 2] * 2 + it % 2] })).toDouble()
            }
            assertEquals(14.0, area, 0.001)
        }
    }
}

private class Drawn(val shape: List<Int>, val closed: Boolean, val tags: Map<String, Any>)

/** Writes just enough of the map tile format for these tests. */
private class TileWriter {
    private val out = mutableListOf<Byte>()

    fun toBytes() = out.toByteArray()

    private fun number(value: Int) {
        var left = value
        while (left and 0x7f.inv() != 0) {
            out += (left and 0x7f or 0x80).toByte()
            left = left ushr 7
        }
        out += left.toByte()
    }

    private fun part(field: Int, bytes: ByteArray) {
        number(field shl 3 or 2)
        number(bytes.size)
        out += bytes.toList()
    }

    private fun inner(field: Int, write: TileWriter.() -> Unit) = part(field, TileWriter().apply(write).toBytes())

    fun layer(name: String, shapes: List<Drawn>) = inner(3) {
        part(1, name.encodeToByteArray())
        val keys = shapes.flatMap { it.tags.keys }.distinct()
        val values = shapes.flatMap { it.tags.values }.distinct()
        for (shape in shapes) inner(2) {
            inner(2) { for ((key, value) in shape.tags) { number(keys.indexOf(key)); number(values.indexOf(value)) } }
            inner(4) {
                var x = 0
                var y = 0
                for (k in shape.shape.indices step 2) {
                    if (k == 0) number(1 shl 3 or 1)
                    if (k == 2) number(shape.shape.size / 2 - 1 shl 3 or 2)
                    val dx = shape.shape[k] - x
                    val dy = shape.shape[k + 1] - y
                    number(dx shl 1 xor (dx shr 31))
                    number(dy shl 1 xor (dy shr 31))
                    x += dx
                    y += dy
                }
                if (shape.closed) number(1 shl 3 or 7)
            }
        }
        for (key in keys) part(3, key.encodeToByteArray())
        for (value in values) inner(4) {
            if (value is String) part(1, value.encodeToByteArray()) else {
                number(4 shl 3)
                number(value as Int)
            }
        }
    }
}
