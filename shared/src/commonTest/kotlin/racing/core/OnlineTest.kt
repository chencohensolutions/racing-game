package racing.core

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two or more phones in one test, with a connection that is slow in an uneven way. */
class OnlineTest {
    private val track = Tracks.donutHills().track

    private class Wire(val clock: () -> Float, val delay: Float, val jitter: Float) {
        val random = GameRandom(5)
        val queue = ArrayDeque<Pair<Float, ByteArray>>()
        var bytes = 0
        fun put(message: ByteArray) {
            val arrives = clock() + delay + random.next() * jitter
            bytes += message.size
            queue += maxOf(arrives, queue.lastOrNull()?.first ?: 0f) to message
        }
        fun take(): ByteArray? = if (queue.isNotEmpty() && queue.first().first <= clock()) queue.removeFirst().second else null
    }

    private class End(val out: Wire, val into: Wire) : Link {
        override var isOpen = true
        override fun send(message: ByteArray) = out.put(message)
        override fun receive() = into.take()
    }

    private inner class Party(guestCount: Int, delay: Float, jitter: Float) {
        var now = 0f
        val host = HostRoom(track, 3)
        val hostEnds = mutableListOf<End>()
        val guests = List(guestCount) {
            val up = Wire({ now }, delay, jitter)
            val down = Wire({ now }, delay, jitter)
            hostEnds += End(down, up).also { host.add(it) }
            GuestRoom(track, End(up, down))
        }

        /** The guest's screen is a little faster than the host's. */
        fun run(seconds: Float, each: () -> Unit = {}) {
            val end = now + seconds
            while (now < end) {
                now += 1f / 60f
                host.update()
                host.session?.let { it.setPlayerInput(0, steerFor(it.race, 0), boost = sin(now) > 0.7f); it.advance(1f / 60f) }
                for (guest in guests) {
                    guest.update()
                    guest.session?.let {
                        it.setPlayerInput(guest.me, steerFor(it.race, guest.me), boost = sin(now * 1.3f) > 0.5f)
                        it.advance(1f / 59.7f)
                    }
                }
                each()
            }
        }
    }

    private fun steerFor(race: Race, kart: Int): Float {
        val k = race.karts[kart]
        val goal = track.wrap(k.sample + 8)
        return (-wrapAngle(kotlin.math.atan2(track.x[goal] - k.x, track.z[goal] - k.z) - k.yaw) * 2f).coerceIn(-1f, 1f)
    }

    @Test
    fun stateSurvivesTheTrip() {
        val a = Race(track, seed = 4, playerIds = setOf(0, 1))
        repeat(60 * 40) { a.step(); a.events.clear() }
        val bytes = StateStream.writer().also { a.sync(it) }.toBytes()
        val b = Race(track, seed = 4, playerIds = setOf(0, 1))
        val reader = StateStream.reader(bytes)
        b.sync(reader)
        assertTrue(reader.isAtEnd)
        // From here both must go on in exactly the same way.
        repeat(60 * 20) { a.step(); b.step(); a.events.clear(); b.events.clear() }
        for (i in a.karts.indices) assertEquals(a.karts[i].travelled, b.karts[i].travelled)
        println("State size ${bytes.size} bytes")
    }

    @Test
    fun everyoneSeesTheSameRace() {
        for ((delay, jitter) in listOf(0.005f to 0.01f, 0.04f to 0.04f, 0.09f to 0.06f)) {
            val party = Party(3, delay, jitter)
            party.run(1f)
            assertEquals(4, party.host.people)
            party.host.start()
            party.run(6f)
            val jumps = mutableListOf<Float>()
            val lasts = party.guests.map { FloatArray(2) }
            var worstAhead = 0
            party.run(150f) {
                for ((g, guest) in party.guests.withIndex()) {
                    val pose = guest.session!!.poses[guest.me]
                    val last = lasts[g]
                    if (last[0] != 0f || last[1] != 0f) jumps += sqrt((pose.x - last[0]) * (pose.x - last[0]) + (pose.z - last[1]) * (pose.z - last[1]))
                    last[0] = pose.x
                    last[1] = pose.z
                    worstAhead = maxOf(worstAhead, guest.session!!.ahead)
                }
            }
            jumps.sort()
            val real = party.host.session!!.race
            for (guest in party.guests) {
                assertEquals(guest.me, party.guests.indexOf(guest) + 1)
                for (kart in real.karts) {
                    val seen = guest.session!!.race.karts[kart.id]
                    assertTrue(abs(seen.travelled - kart.travelled) < 25f, "kart ${kart.id}: ${seen.travelled} and ${kart.travelled}")
                    assertTrue(abs(seen.stats.bumps - kart.stats.bumps) <= 2)
                }
            }
            println("Delay $delay: ahead at most $worstAhead steps, longest move in a frame ${jumps.last()} m, 99.9% ${jumps[jumps.size * 999 / 1000]} m, one guest gets ${party.hostEnds[0].out.bytes / 157 / 1000f} kB/s")
            assertTrue(jumps[jumps.size * 999 / 1000] < 2f)
        }
    }

    @Test
    fun theComputerTakesOverWhenSomebodyLeaves() {
        val party = Party(2, 0.02f, 0.01f)
        party.run(1f)
        party.host.start()
        party.run(8f)
        party.hostEnds[0].isOpen = false
        party.run(1f)
        val race = party.host.session!!.race
        assertTrue(!race.isPlayer(1) && race.isPlayer(2))
        assertEquals(2, party.host.people)
        val before = race.karts[1].travelled
        party.run(10f)
        assertTrue(race.karts[1].travelled > before + 150f)
        assertEquals(race.isPlayer(1), party.guests[1].session!!.race.isPlayer(1))
    }

    @Test
    fun tapsAndEventsArrive() {
        val party = Party(1, 0.05f, 0.05f)
        party.run(1f)
        party.host.start()
        party.run(5f)
        val guest = party.guests[0]
        val heard = mutableListOf<EventType>()
        guest.session!!.setPlayerInput(1, 0f, boost = false, honk = true)
        party.run(1f) {
            val events = guest.session!!.race.events
            for (i in 0 until events.size) if (events.kart(i) == 1) heard += events.type(i)
            events.clear()
        }
        assertEquals(1, party.host.session!!.race.karts[1].stats.honks)
        assertEquals(1, heard.count { it == EventType.HONK })
    }

    @Test
    fun aNewRaceStartsForEveryone() {
        val party = Party(2, 0.03f, 0.02f)
        party.run(1f)
        party.host.start()
        party.run(8f)
        val old = party.guests[0].session
        party.host.start()
        party.run(1f)
        assertTrue(party.guests[0].session !== old)
        assertEquals(Phase.COUNTDOWN, party.guests[0].session!!.race.phase)
    }

    @Test
    fun theHostChoosesHowManyRace() {
        val party = Party(1, 0.03f, 0.02f)
        val host = party.host
        party.run(1f)
        assertEquals(8, host.racers)
        host.addRacer()
        assertEquals(8, host.racers)
        repeat(3) { host.removeRacer() }
        assertEquals(5, host.racers)
        host.start()
        party.run(8f)
        val guest = party.guests[0]
        for (race in listOf(host.session!!.race, guest.session!!.race)) {
            assertEquals(5, race.karts.size)
            assertEquals(2, race.karts.count { race.isPlayer(it.id) })
        }
        repeat(9) { host.removeRacer() }
        assertEquals(2, host.racers)
        host.start()
        party.run(8f)
        assertEquals(2, guest.session!!.race.karts.size)
        assertTrue(abs(guest.session!!.race.karts[0].travelled - host.session!!.race.karts[0].travelled) < 25f)
        host.addRacer()
        assertEquals(3, host.racers)
    }

    @Test
    fun onlyPeopleStaysOnlyPeopleWhenSomebodyJoins() {
        val party = Party(3, 0.02f, 0.01f)
        repeat(8) { party.host.removeRacer() }
        assertEquals(1, party.host.racers)
        party.run(1f)
        assertEquals(4, party.host.racers)
        party.host.start()
        party.run(5f)
        for (guest in party.guests) assertEquals(4, guest.session!!.race.karts.size)
    }
}
