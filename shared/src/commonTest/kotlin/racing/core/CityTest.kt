package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
        val shops = mutableListOf<Drawn>()
        for (i in 0 until size - 1) for (j in 0 until size - 1) {
            // In the first house of each block, and the number on the second.
            shops += Drawn(listOf(x(i + 0.15), y(j + 0.12)), closed = false, if ((i + j) % 2 == 0) mapOf("name" to "Pizza $i $j", "class" to "restaurant") else mapOf("name" to "School $i $j", "class" to "school"))
            shops += Drawn(listOf(x(i + 0.37), y(j + 0.12)), closed = false, mapOf("housenumber" to "${i * 10 + j}"))
        }
        // Real tiles end a little outside their own square.
        fun seen(d: Drawn) = !d.closed || d.shape.indices.all { d.shape[it] in -64..4160 }
        return TileWriter().apply {
            layer("transportation", streets)
            layer("transportation_name", names)
            layer("building", houses.filter(::seen))
            val inside = shops.filter { it.shape.all { at -> at in 0..4095 } }
            layer("poi", inside.filter { "class" in it.tags })
            layer("housenumber", inside.filter { "housenumber" in it.tags })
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
    fun nothingStandsOnTheStreets() {
        val layout = routes.first().layout
        val city = assertNotNull(layout.city)
        val town = assertNotNull(layout.track.town)
        assertTrue(city.buildings.size > 30, "Only ${city.buildings.size} buildings")
        for (street in town.streets) for (part in 0..10) {
            val x = street.x1 + (street.x2 - street.x1) * part / 10
            val z = street.z1 + (street.z2 - street.z1) * part / 10
            for (building in city.buildings) assertTrue(distanceTo(building.outline, x, z) >= street.halfWidth + 3.3f, "Building on ${street.name}")
        }
        for (prop in layout.props) if (prop.kind != PropKind.DONUT_ARCH && prop.kind != PropKind.CLOUD) assertTrue(!town.isStreet(prop.x, prop.z, 1f), "${prop.kind} on a street")
        for (board in city.boards) if (board.post) assertTrue(!town.isStreet(board.x, board.z, 0.5f), "${board.text} on a street")
    }

    /** Drives the player's kart to each of these places in turn, by hand. */
    private fun Race.driveTo(vararg goals: Pair<Float, Float>, seconds: Float = 30f): Boolean {
        val kart = karts[0]
        for ((x, z) in goals) {
            var left = seconds
            while (true) {
                val dx = x - kart.x
                val dz = z - kart.z
                if (dx * dx + dz * dz < 36f) break
                inputs[0].set((-wrapAngle(atan2(dx, dz) - kart.yaw) * 2.5f).coerceIn(-1f, 1f), boost = false, honk = false)
                step()
                events.clear()
                left -= Race.STEP
                if (left < 0f) return false
            }
        }
        return true
    }

    private fun alone(): Race {
        val race = Race(routes.first().layout.track, kartCount = 1, seed = 5)
        while (race.phase == Phase.COUNTDOWN) race.step()
        return race
    }

    @Test
    fun arrowSignsFenceTheTurnsAndBreak() {
        val race = alone()
        val track = race.track
        val town = assertNotNull(track.town)
        val signs = race.signs.all
        assertTrue(signs.size >= 6, "Only ${signs.size} signs")
        println("Signs in the test town: ${signs.size}, on a lap of ${track.length} m")
        for (sign in signs) {
            // Beside the road, on its outside, and not in a house.
            val off = track.offsetAt(sign.x, sign.z, sign.sample)
            assertTrue(abs(off) > track.halfWidth, "A sign on the road, at $off")
            assertFalse(town.hitsWall(sign.x, sign.z, 1f))
            assertTrue(sign.stands)
        }
        // A fence is several boards that point the same way.
        assertTrue(signs.zipWithNext().any { (a, b) -> a.pointsLeft == b.pointsLeft && abs(a.x - b.x) + abs(a.z - b.z) < 12f })
        // Into it: it breaks, flies the kart's way, costs a little speed, and a new one stands there later.
        val kart = race.karts[0]
        val sign = signs.first()
        kart.x = sign.x - sin(sign.yaw + PI_F) * 4f
        kart.z = sign.z - cos(sign.yaw + PI_F) * 4f
        kart.yaw = wrapAngle(sign.yaw + PI_F)
        KartPhysics.follow(kart, track)
        KartPhysics.setSpeed(kart, 25f)
        var broke = false
        repeat(40) {
            race.step()
            if ((0 until race.events.size).any { race.events.type(it) == EventType.SIGN_BROKEN }) broke = true
            race.events.clear()
        }
        assertTrue(broke)
        assertFalse(sign.stands)
        assertTrue(kart.stats.signs >= 1)
        assertTrue(sign.flyX * sin(kart.yaw) + sign.flyZ * cos(kart.yaw) > 10f)
        repeat(60 * 6) { race.step(); race.events.clear() }
        assertTrue(sign.stands, "No new sign was put up")
    }

    @Test
    fun aWrongTurnLeadsIntoAnotherStreet() {
        val race = alone()
        val track = race.track
        val town = assertNotNull(track.town)
        // A street that leaves the lap, as seen from somewhere on the lap.
        val (from, street) = town.streets.filter { !it.onLap && it.name != null }.firstNotNullOf { s ->
            val i = track.nearest(s.x1, s.z1, -1)
            val near = sqrt((track.x[i] - s.x1) * (track.x[i] - s.x1) + (track.z[i] - s.z1) * (track.z[i] - s.z1)) < 2f
            val square = abs((s.x2 - s.x1) * track.dirX[i] + (s.z2 - s.z1) * track.dirZ[i]) < 5f
            if (near && square && i * track.step in 60f..track.length - 60f) i to s else null
        }
        val kart = race.karts[0]
        KartPhysics.place(kart, track, (from - 15) * track.step, 0f)
        val before = kart.travelled
        assertTrue(race.driveTo(street.x1 to street.z1, street.x2 to street.z2, seconds = 15f), "Stuck at ${kart.x}, ${kart.z}")
        assertTrue(kart.astray && !kart.onGrass)
        assertEquals(street.name, town.nameAt(kart.x, kart.z, kart.yaw))
        // It can go back to the lap, and doesn't get closer to the finish on the way.
        assertTrue(kart.travelled < before + 60f)
        race.takeBack(kart)
        race.step()
        assertTrue(!kart.astray)
    }

    @Test
    fun aKartCannotCutCheckpoints() {
        val race = alone()
        val track = race.track
        val town = assertNotNull(track.town)
        val kart = race.karts[0]
        assertTrue(town.gates.size >= 5)
        fun crossLine(metres: Float) {
            val travelled = kart.travelled
            val passed = kart.passed
            KartPhysics.place(kart, track, metres, 0f)
            KartPhysics.setSpeed(kart, 30f)
            kart.travelled = travelled
            kart.passed = passed
            kart.furthest = travelled
            repeat(30) { race.step(); race.events.clear() }
        }
        crossLine(track.length - 5f)
        assertEquals(0, kart.passed)
        // Straight to the third one doesn't count.
        crossLine(town.gates[3] * track.step - 5f)
        assertEquals(0, kart.passed)
        assertTrue(kart.travelled < town.gates[1] * track.step)
        // Around the first one and back on the lap before the second: that one is forgiven, and only that one.
        crossLine(town.gates[1] * track.step + 25f)
        assertEquals(1, kart.passed)
        assertTrue(kart.travelled > town.gates[1] * track.step && kart.travelled < town.gates[2] * track.step)
        crossLine(town.gates[4] * track.step + 25f)
        assertEquals(1, kart.passed)
        for (gate in 2 until town.gates.size) crossLine(town.gates[gate] * track.step - 5f)
        assertEquals(1, race.lapOf(kart))
        crossLine(track.length - 5f)
        assertEquals(2, race.lapOf(kart))
    }

    @Test
    fun frontWheelsGoOverARampFirst() {
        val race = alone()
        val kart = race.karts[0]
        val track = race.track
        val top = track.shape.y.indices.maxBy { track.shape.y[it] }
        val height = track.shape.y[top]
        assertTrue(height > 0.5f, "No ramp")
        KartPhysics.place(kart, track, top * track.step - 30f, 0f)
        KartPhysics.setSpeed(kart, 25f)
        var noseUp = 0f
        var frontIsOver = false
        var highest = 0f
        var lowest = 0f
        repeat(150) {
            race.step()
            noseUp = maxOf(noseUp, kart.tilt)
            highest = maxOf(highest, kart.height)
            lowest = minOf(lowest, kart.body)
            if (kart.wheelGround[0] < kart.wheelGround[2] - 0.15f) frontIsOver = true
        }
        assertTrue(noseUp > 0.08f, "Nose at $noseUp")
        assertTrue(frontIsOver, "The front wheels never went over the top before the back wheels")
        assertTrue(highest > 0.5f, "Flew $highest")
        assertTrue(lowest > -0.25f, "Sank to $lowest")
        assertEquals(0f, kart.height, "Still in the air")
    }

    @Test
    fun nobodyGetsStuckAtTheSideOfARamp() {
        val track = routes.first().layout.track
        val top = track.shape.y.indices.maxBy { track.shape.y[it] }
        for (side in listOf(-1f, 1f)) for (turned in listOf(0.9f, 1.57f, 2.2f)) {
            val race = alone()
            val kart = race.karts[0]
            KartPhysics.place(kart, track, top * track.step - 2f, side * (Track.RAMP_HALF + 1.5f))
            kart.yaw = wrapAngle(kart.yaw - side * turned)
            val x = kart.x
            val z = kart.z
            var nose = 0f
            repeat(60 * 4) { race.step(); if (it < 60) nose = maxOf(nose, kart.nose) }
            val away = hypot(kart.x - x, kart.z - z)
            assertTrue(away > 12f, "Only $away m away from side $side, turned by $turned")
            assertTrue(nose < 0.3f, "Nose at $nose, turned by $turned")
        }
    }

    @Test
    fun housesStopKarts() {
        val race = alone()
        val kart = race.karts[0]
        val city = assertNotNull(routes.first().layout.city)
        for (building in city.buildings.take(12)) {
            val x = (building.outline.indices step 2).map { building.outline[it] }.average().toFloat()
            val z = (building.outline.indices step 2).map { building.outline[it + 1] }.average().toFloat()
            KartPhysics.place(kart, race.track, race.track.nearest(x, z, -1) * race.track.step, 0f)
            race.driveTo(x to z, seconds = 4f)
            assertTrue(distanceTo(building.outline, kart.x, kart.z) > 1f, "Inside a house")
        }
        assertTrue(kart.stats.wallHits > 5)
    }

    @Test
    fun aKartFindsItsWayOutBetweenHouses() {
        // A yard with one way out, to the north.
        val walls = listOf(floatArrayOf(-12f, -12f, -5f, -12f, -5f, 12f, -12f, 12f), floatArrayOf(5f, -12f, 12f, -12f, 12f, 12f, 5f, 12f), floatArrayOf(-12f, -20f, 12f, -20f, 12f, -12f, -12f, -12f))
        val town = Town(emptyList(), walls, intArrayOf(0))
        assertTrue(abs(town.wayOut(0f, -9f, PI_F)) < 0.01f)
    }

    @Test
    fun theCameraStaysOutOfShopFronts() {
        val layout = routes.first().layout
        val town = assertNotNull(layout.track.town)
        for (board in assertNotNull(layout.city).boards) if (board.kind == BoardKind.NAME && !board.post) assertTrue(town.isInHouse(board.x + board.faceX * 2f, board.z + board.faceZ * 2f))
    }

    @Test
    fun signsSayWhatTheMapKnows() {
        val city = assertNotNull(routes.first().layout.city)
        val boards = city.boards.groupBy { it.kind }
        assertTrue(boards.getValue(BoardKind.STREET).size > 8)
        assertTrue(boards.getValue(BoardKind.STREET).any { it.text.startsWith("North") } && boards.getValue(BoardKind.STREET).any { it.text.startsWith("East") })
        assertTrue(boards.getValue(BoardKind.NAME).any { it.text.startsWith("Pizza") && it.place == PlaceKind.FOOD })
        assertTrue(city.fronts.any { it.icon == "🍕" } && city.fronts.any { it.kind == PlaceKind.SCHOOL && it.isWhole })
        assertTrue(boards.getValue(BoardKind.HOUSE_NUMBER).isNotEmpty())
        // A name hangs on the outside of a wall.
        for (board in boards.getValue(BoardKind.NAME)) if (!board.post) assertTrue(city.buildings.none { isInside(it.outline, board.x + board.faceX * 0.2f, board.z + board.faceZ * 0.2f) }, board.text)
    }

    @Test
    fun placesGetTheRightPicture() {
        fun icon(name: String, category: String) = PlaceKinds.read(name, category, 0f, 0f)?.icon
        assertEquals("🍕", icon("פיצה טעימה", "restaurant"))
        assertEquals("🍕", icon("Roma", "pizza_restaurant"))
        assertEquals("💈", icon("Cut", "barber"))
        assertEquals("🍺", icon("Joe's", "bar"))
        assertEquals("🏦", icon("Leumi", "bank_or_credit_union"))
        assertEquals("💊", icon("Well", "pharmacy_and_drug_store"))
        assertEquals("🕍", icon("Central", "jewish_place_of_worship"))
        assertEquals(null, icon("Somebody", "attorney_or_law_firm"))
        assertEquals(null, icon("Lot", "parking"))
    }

    @Test
    fun aHugeTileOfPlacesBecomesAShortList() {
        fun shop(name: String, sure: Float, category: String) = Drawn(listOf(2048, 2048), closed = false, mapOf(
            "@name" to name, "confidence" to sure, "basic_category" to "restaurant", "taxonomy" to "{\"primary\":\"$category\",\"hierarchy\":[]}", "phones" to "x".repeat(5000),
        ))
        val tile = TileWriter().apply { layer("place", listOf(shop("Corner\tPizza", 0.9f, "pizza_restaurant"), shop("Closed", 0.2f, "restaurant"), shop("Law", 0.9f, "lawyer"))) }.toBytes()
        val short = shortenPlaces(BytesInMemory(tile))
        assertTrue(short.size < 200, "Still ${short.size} bytes")
        val places = readPlaces(short, { it }, { _, _ -> true })
        assertEquals(listOf("Corner Pizza", "Law"), places.map { it.name })
        assertEquals("🍕", places.first().icon)
        assertEquals(2048f, places.first().x)
        assertFailsWith<IllegalArgumentException> { shortenPlaces(BytesInMemory(tile.copyOf(tile.size / 2))) }
    }

    @Test
    fun aTileIsFoundInsideAnArchive() {
        assertEquals(315795692L, TileArchive.numberOf(14, MapTile(9774, 6649)))
        assertEquals(76L, TileArchive.numberOf(3, MapTile(5, 2)))
        val header = ByteArray(127)
        "PMTiles".encodeToByteArray().copyInto(header)
        header[7] = 3
        header[8] = 127; header[16] = 10
        header[40] = 50; header[56] = 100
        val archive = TileArchive.read(header)
        assertEquals(127L, archive.root.offset)
        // Three entries: number 70, numbers 75 to 77, and a directory from 90 on.
        val directory = byteArrayOf(3, 70, 5, 15, 1, 3, 0, 20, 30, 40, 1, 0, 8)
        val tile = assertNotNull(archive.find(directory, 3, MapTile(5, 2)))
        assertTrue(tile.isTile)
        assertEquals(120L to 30, tile.part.offset to tile.part.length)
        assertFailsWith<IllegalArgumentException> { TileArchive.read(ByteArray(200)) }
        assertEquals(null, archive.find(byteArrayOf(1, 70, 1, 20, 1), 3, MapTile(5, 2)))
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
        val track = routes.first().layout.track
        val name = assertNotNull(assertNotNull(track.town).nameAt(track.x[0], track.z[0], atan2(track.dirX[0], track.dirZ[0])))
        assertTrue(name.startsWith("North") || name.startsWith("East"))
        assertTrue(city.buildings.all { it.kind != null || it.walls[0] > 0.9f && it.walls[1] < 0.01f })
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
            if (value is String) part(1, value.encodeToByteArray()) else if (value is Float) {
                number(2 shl 3 or 5)
                for (k in 0..3) out += (value.toRawBits() ushr (8 * k)).toByte()
            } else {
                number(4 shl 3)
                number(value as Int)
            }
        }
    }
}
