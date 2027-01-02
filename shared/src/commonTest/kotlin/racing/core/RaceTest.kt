package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RaceTest {
    private val track = Tracks.donutHills().track

    private fun run(race: Race, maxSeconds: Float = 300f, each: (Race) -> Unit = {}) {
        var steps = (maxSeconds / Race.STEP).toInt()
        while (race.phase != Phase.FINISHED && steps-- > 0) {
            race.step()
            race.events.clear()
            each(race)
        }
    }

    @Test
    fun computerDriversFinishInAboutThreeMinutes() {
        val race = Race(track, seed = 3, playerIds = emptySet())
        run(race)
        assertEquals(Phase.FINISHED, race.phase)
        val times = race.karts.map { it.finishTime }
        assertTrue(times.min() > 120f, "Too fast: $times")
        assertTrue(times.max() < 200f, "Too slow: $times")
    }

    @Test
    fun raceStaysClose() {
        val race = Race(track, seed = 5, playerIds = emptySet())
        run(race)
        val times = race.karts.map { it.finishTime }.sorted()
        assertTrue(times.last() - times.first() < 30f, "Spread out: $times")
    }

    @Test
    fun kartsOnlyGoFarFromTheRoadWhenKnockedOff() {
        val race = Race(track, seed = 9, playerIds = emptySet())
        run(race) {
            for (kart in it.karts) {
                if (kart.isOut) continue
                val i = track.nearest(kart.x, kart.z, -1)
                val offset = abs(track.offsetAt(kart.x, kart.z, i))
                assertTrue(offset < track.halfWidth + Track.GRASS_WIDTH + 1.5f, "Kart ${kart.id} is $offset m from the centre")
            }
        }
    }

    @Test
    fun aKartThatNeverSteersStillMovesAndNeverStops() {
        val race = Race(track, kartCount = 1, seed = 1)
        repeat(60 * 30) { race.step() }
        val kart = race.karts[0]
        assertTrue(kart.speed > 5f, "Stuck at speed ${kart.speed}")
        assertTrue(kart.stats.wallHits > 0)
        assertTrue(kart.travelled > 100f, "Only drove ${kart.travelled} m")
    }

    @Test
    fun nobodyMovesBeforeGo() {
        val race = Race(track)
        val x = race.karts[0].x
        repeat(60 * 2) { race.step() }
        assertEquals(Phase.COUNTDOWN, race.phase)
        assertEquals(x, race.karts[0].x)
        repeat(70) { race.step() }
        assertEquals(Phase.RACING, race.phase)
    }

    @Test
    fun sameSeedGivesTheSameRace() {
        fun result(): List<Float> = Race(track, seed = 42, playerIds = emptySet()).also { run(it) }.karts.map { it.finishTime }
        assertEquals(result(), result())
    }

    @Test
    fun everyPlaceIsTakenOnce() {
        val race = Race(track, seed = 2, playerIds = emptySet())
        run(race) { r -> assertEquals((1..8).toList(), r.karts.map { it.place }.sorted()) }
        for (p in 1..7) assertTrue(race.kartInPlace(p).finishTime <= race.kartInPlace(p + 1).finishTime)
    }

    @Test
    fun steeringRightTurnsRight() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 4) { race.step() }
        val before = race.karts[0].yaw
        race.inputs[0].set(1f, boost = false, honk = false)
        repeat(20) { race.step() }
        assertTrue(wrapAngle(race.karts[0].yaw - before) < -0.1f)
    }

    @Test
    fun holdingATurnDriftsAndLettingGoGivesABurst() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 5) { race.step() }
        val kart = race.karts[0]
        race.inputs[0].set(-1f, boost = false, honk = false)
        repeat(20) { race.step() }
        assertEquals(0, kart.drift, "Drift started too early")
        repeat(8) { race.step() }
        assertEquals(-1, kart.drift)
        kart.driftTime = 1f
        race.inputs[0].set(0f, boost = false, honk = false)
        race.events.clear()
        race.step()
        assertEquals(0, kart.drift)
        assertEquals(EventType.DRIFT_BURST, race.events.type(0))
    }

    @Test
    fun boostIsFasterAndRunsOut() {
        val flat = Track("flat", floatArrayOf(0f, 0f, 0f, 200f, 0f, 400f, -80f, 480f, -160f, 400f, -160f, 0f, -80f, -80f), 8.5f)
        val race = Race(flat, kartCount = 1)
        repeat(60 * 6) { race.step() }
        val kart = race.karts[0]
        val normal = kart.speed
        kart.boostMeter = 1f
        race.inputs[0].set(0f, boost = true, honk = false)
        repeat(40) { race.step() }
        assertTrue(kart.boosting)
        assertTrue(kart.speed > normal + 5f, "${kart.speed} against $normal")
        repeat(60 * 2) { race.step() }
        assertTrue(kart.boostMeter < KartRules.METER_TO_START)
    }

    @Test
    fun honkMakesNeighboursHopButNotTheHonker() {
        val race = Race(track, seed = 1)
        repeat(60 * 3 + 5) { race.step() }
        race.events.clear()
        race.inputs[0].set(0f, boost = false, honk = true)
        race.step()
        assertEquals(1, race.karts[0].stats.honks)
        assertEquals(Face.SHOCKED, race.karts[1].face)
        // The springs have to let go of the road first.
        repeat(6) { race.step() }
        assertEquals(0f, race.karts[0].height)
        assertTrue(race.karts[1].height > 0f)
        assertEquals(1, race.karts[0].stats.honks, "The honk has a cooldown")
    }

    @Test
    fun lapsOnlyCountForwards() {
        val race = Race(track, kartCount = 1)
        val kart = race.karts[0]
        assertTrue(kart.travelled < 0f)
        assertEquals(1, race.lapOf(kart))
        // Facing backwards at the start must not count as a lap.
        kart.yaw = wrapAngle(kart.yaw + PI_F)
        KartPhysics.setSpeed(kart, 0f)
        repeat(60 * 8) { race.step() }
        assertTrue(kart.travelled < 0f)
        assertEquals(1, race.lapOf(kart))
        assertTrue(kart.stats.backwardsSeconds > 1f)
        assertFalse(kart.finished)
    }

    @Test
    fun everyoneGetsAnAwardAndOnlyOneWins() {
        val race = Race(track, seed = 6, playerIds = emptySet())
        run(race)
        val awards = Awards.give(race)
        assertEquals(8, awards.size)
        assertEquals(Award.WINNER, awards[race.kartInPlace(1).id])
        for (award in Award.entries - Award.TRIED_HARD) assertTrue(awards.count { it == award } <= 1)
    }

    /** Two karts side by side on the straight, the first one [gap] metres from the left edge. */
    private fun sideBySide(gap: Float): Race {
        val race = Race(track, kartCount = 2, playerIds = setOf(0, 1))
        repeat(60 * 4) { race.step() }
        val victim = race.karts[0]
        KartPhysics.place(victim, track, 30f, track.halfWidth - gap)
        KartPhysics.place(race.karts[1], track, 30f, track.halfWidth - gap - 2.6f)
        for (kart in race.karts) KartPhysics.setSpeed(kart, 28f)
        race.events.clear()
        return race
    }

    @Test
    fun aHardShoveNearTheEdgeKnocksARivalOffAndTheyComeBack() {
        val race = sideBySide(gap = 1.5f)
        val (victim, attacker) = race.karts
        // Comes from a little behind, at an angle.
        KartPhysics.place(attacker, track, 28.5f, track.halfWidth - 4.5f)
        attacker.yaw += 0.5f
        KartPhysics.setSpeed(attacker, 40f)
        repeat(60) { if (attacker.stats.knockouts == 0) race.step() }
        assertTrue(victim.isOut, "Nobody flew off")
        assertTrue(abs(victim.roll) > 1f, "Out without tipping over")
        assertEquals(1, attacker.stats.knockouts)
        val types = (0 until race.events.size).map { race.events.type(it) }
        assertTrue(types.indexOf(EventType.OUT) == types.indexOf(EventType.KNOCKOUT) + 1)
        val before = victim.travelled
        repeat(60 * 5) { race.step() }
        assertFalse(victim.isOut)
        assertTrue(abs(track.offsetAt(victim.x, victim.z, victim.sample)) < track.halfWidth)
        assertTrue(victim.travelled > before - 1f)
    }

    @Test
    fun grassIsFastAndBouncy() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 6) { race.step() }
        val kart = race.karts[0]
        val onRoad = kart.speed
        KartPhysics.place(kart, track, 40f, track.halfWidth + 5f)
        KartPhysics.setSpeed(kart, onRoad)
        var highest = 0f
        repeat(70) { race.step(); highest = maxOf(highest, kart.height) }
        assertTrue(kart.onGrass)
        assertTrue(highest > 0.15f, "No bounce")
        assertFalse(kart.isOut)
        assertTrue(kart.speed > onRoad * 0.8f && kart.speed < onRoad * 0.95f, "${kart.speed} against $onRoad")
    }

    @Test
    fun knockoutsHappenButNotAllTheTime() {
        var total = 0
        for (seed in 1..4) total += Race(track, seed = seed, playerIds = emptySet()).also { run(it) }.karts.sumOf { it.stats.knockouts }
        println("Knockouts in 4 races: $total")
        assertTrue(total in 4..120, "$total knockouts in 4 races")
    }

    @Test
    fun aGentlePushDoesNotTipAnybodyOver() {
        val race = sideBySide(gap = 1.5f)
        race.karts[1].yaw += 0.15f
        KartPhysics.setSpeed(race.karts[1], 28f)
        repeat(60 * 2) { race.step() }
        assertEquals(0, race.karts.sumOf { it.stats.knockouts })
    }

    @Test
    fun aPushMovesBothKartsAlike() {
        val a = Kart(0)
        val b = Kart(1)
        b.x = 2.2f
        KartPhysics.setSpeed(a, 30f)
        KartPhysics.setSpeed(b, 30f)
        b.vx = -8f
        val contact = Contact()
        assertTrue(Collision.find(a, b, contact))
        Collision.resolve(a, b, contact)
        assertEquals(-8f, a.vx + b.vx, 0.01f)
        assertEquals(60f, a.vz + b.vz, 0.01f)
        assertTrue(a.vx < -4f, "Pushed with ${a.vx}")
        assertTrue(a.loose, "The tyres hold on")
    }

    private fun hit(offsetBehind: Float, sideways: Float): Kart {
        val a = Kart(0)
        val b = Kart(1)
        KartPhysics.setSpeed(a, 24f)
        KartPhysics.setSpeed(b, 34f)
        b.x = sideways
        b.z = -offsetBehind
        val contact = Contact()
        assertTrue(Collision.find(a, b, contact))
        Collision.resolve(a, b, contact)
        return a
    }

    @Test
    fun aHitOnACornerSwirlsAndAHitInTheMiddlePushes() {
        val corner = hit(offsetBehind = 3.3f, sideways = 1.7f)
        assertTrue(corner.swirling, "Spin is only ${corner.spin}")
        val middle = hit(offsetBehind = 3.3f, sideways = 0f)
        assertFalse(middle.swirling)
        assertTrue(abs(middle.spin) < 0.1f)
        assertTrue(middle.vz > 27f, "Not pushed: ${middle.vz}")
        // Hit on the other corner, it turns the other way.
        assertTrue(hit(3.3f, 1.7f).spin * hit(3.3f, -1.7f).spin < 0f)
    }

    @Test
    fun aSwirlingKartFacesTheRoadAgainAndDrivesOn() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 6) { race.step() }
        val kart = race.karts[0]
        kart.spin = 11f
        Collision.startSwirl(kart)
        repeat(60 * 3) { race.step() }
        assertFalse(kart.swirling)
        assertTrue(abs(wrapAngle(kart.yaw - kart.roadYaw)) < 1f)
        assertTrue(kart.speed > 15f)
    }

    @Test
    fun theDriverBringsTheKartBackStepByStep() {
        val race = sideBySide(gap = 1.5f)
        val kart = race.karts[0]
        KartPhysics.place(kart, track, 30f, track.halfWidth + 1f)
        // Slides to the left at 11 metres a second.
        kart.vx += track.dirZ[kart.sample] * 11f
        kart.vz -= track.dirX[kart.sample] * 11f
        kart.shovedBy = 1
        assertTrue(Tumble.trip(kart))
        OffRoadRescue.start(kart)
        val seen = mutableListOf(kart.outStage)
        var biggestJump = 0f
        repeat(60 * 5) {
            val x = kart.x
            val z = kart.z
            race.step()
            if (kart.isOut) biggestJump = maxOf(biggestJump, abs(kart.x - x) + abs(kart.z - z))
            if (seen.last() != kart.outStage) seen += kart.outStage
        }
        assertEquals(OutStage.entries.drop(1) + OutStage.RACING, seen)
        assertTrue(biggestJump < 1f, "It jumped $biggestJump m")
    }

    @Test
    fun theBrakeStopsAKartAndThenItRollsBackwards() {
        val race = Race(track, kartCount = 1, playerIds = setOf(0))
        repeat(60 * 4) { race.step() }
        val kart = race.karts[0]
        KartPhysics.place(kart, track, 780f, 0f)
        KartPhysics.setSpeed(kart, 36f)
        val from = kart.travelled
        race.inputs[0].brake = true
        var steps = 0
        while (kart.speed > 0.5f && steps++ < 600) race.step()
        assertTrue(steps < 90, "It took $steps steps to stop")
        val stopped = kart.travelled - from
        assertTrue(stopped in 8f..30f, "It stopped after $stopped m")
        // Held on, it rolls back, slowly, and the wheel turns the nose the other way.
        race.inputs[0].steer = 1f
        val yaw = kart.yaw
        repeat(120) { race.step() }
        assertTrue(kart.speed < -3f && kart.speed >= -KartRules.REVERSE_SPEED - 0.5f, "Backwards at ${kart.speed}")
        assertTrue(kart.travelled < from + stopped - 3f)
        assertTrue(wrapAngle(kart.yaw - yaw) > 0.2f, "Steering right while rolling back turns the nose left")
        assertFalse(kart.isOut)
        // Let go, and it drives on.
        race.inputs[0].brake = false
        race.inputs[0].steer = 0f
        repeat(120) { race.step() }
        assertTrue(kart.speed > 15f, "Forwards again at ${kart.speed}")
    }

    @Test
    fun nobodyBrakesInTheAirOrBoostsWhileBraking() {
        val race = Race(track, kartCount = 1, playerIds = setOf(0))
        repeat(60 * 4) { race.step() }
        val kart = race.karts[0]
        KartPhysics.place(kart, track, 780f, 0f)
        KartPhysics.setSpeed(kart, 30f)
        kart.boostMeter = 1f
        race.inputs[0].brake = true
        race.inputs[0].boost = true
        repeat(20) { race.step() }
        assertFalse(kart.boosting)
        assertTrue(kart.speed < 25f)
    }

    @Test
    fun statisticsOfARace() {
        for (seed in 1..3) {
            val race = Race(track, seed = seed, playerIds = emptySet())
            var grass = 0
            var steps = 0
            run(race) { grass += it.karts.count { k -> k.onGrass }; steps += 8 }
            println("Race $seed: ${race.karts.minOf { it.finishTime }} to ${race.karts.maxOf { it.finishTime }} s, bumps ${race.karts.sumOf { it.stats.bumps } / 2}, swirls ${race.karts.sumOf { it.stats.swirls }}, knockouts ${race.karts.sumOf { it.stats.knockouts }}, walls ${race.karts.sumOf { it.stats.wallHits }}, weapon hits ${race.karts.sumOf { it.stats.weaponHits }}, fights ${race.karts.sumOf { it.stats.fights } / 2}, grass ${100 * grass / steps}%")
        }
    }
}
