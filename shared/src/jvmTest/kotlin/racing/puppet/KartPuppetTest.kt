package racing.puppet

import racing.core.Chassis
import racing.core.EventType
import racing.core.Race
import racing.core.RaceSession
import racing.core.Tracks
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks the puppets against the real model files in assets/models. */
class KartPuppetTest {
    private fun rig(number: Int) = KartRig(File("../assets/models/kart_$number.rig").readText())

    @Test
    fun everyKartHasTheSameBones() {
        val first = rig(0)
        assertTrue(first.count in 40..255, "${first.count} bones")
        for (number in 1..7) assertEquals(first.names, rig(number).names)
        assertEquals(listOf("duck", "pig", "frog", "cow"), (0..3).map { rig(it).kind })
    }

    @Test
    fun aRaceNeverBreaksAPuppet() {
        val session = RaceSession(Race(Tracks.donutHills().track, seed = 3))
        val puppets = List(8) { KartPuppet(rig(it), it) }
        val player = session.race.karts[0]
        var frame = 0
        // A minute at 50 pictures a second, which is not the pace of the race. Kart 0 weaves, boosts and honks.
        repeat(50 * 60) {
            frame++
            session.setPlayerInput(0, steer = kotlin.math.sin(frame * 0.05f), boost = frame % 300 < 90, honk = frame % 250 == 0)
            session.advance(0.02f)
            val events = session.race.events
            for (i in 0 until events.size) if (events.kart(i) >= 0) puppets[events.kart(i)].on(events.type(i))
            events.clear()
            for ((k, puppet) in puppets.withIndex()) {
                puppet.update(session.race, session.race.karts[k], session.poses[k], null, 0.02f)
                for (value in puppet.matrices) assertTrue(value.isFinite() && abs(value) < 1000f, "Kart $k, frame $frame: $value")
            }
        }
        assertTrue(session.race.karts.maxOf { it.travelled } > 300f, "The race did not move: ${player.travelled}")
    }

    @Test
    fun wheelsStayOnTheRoadAndSpringsGetShorter() {
        val rig = rig(0)
        val session = RaceSession(Race(Tracks.donutHills().track, kartCount = 1, playerIds = emptySet()))
        val puppet = KartPuppet(rig, 0)
        val kart = session.race.karts[0]
        val pose = session.poses[0]
        repeat(30) { puppet.update(session.race, kart, pose, null, 0.016f) }
        val at = FloatArray(3)
        fun springLength(wheel: String): Float {
            val top = rig.bone("shock_top_$wheel")
            val low = rig.bone("shock_bot_$wheel")
            val a = FloatArray(3)
            val b = FloatArray(3)
            carry(puppet, top, rig.x(top), rig.y(top), rig.z(top), a)
            carry(puppet, low, rig.x(low), rig.y(low), rig.z(low), b)
            return length(a[0] - b[0], a[1] - b[1], a[2] - b[2])
        }
        // At rest every bone of the chassis and the wheels is where the model has it.
        val susp = rig.bone("susp_fl")
        carry(puppet, susp, rig.x(susp), rig.y(susp), rig.z(susp), at)
        assertEquals(rig.y(susp), at[1], 0.01f)
        val rest = springLength("fl")

        // Push the front left wheel up into the body: it moves up by that much, and its spring gets shorter.
        pose.wheels[0] = 0.15f
        repeat(60) { puppet.update(session.race, kart, pose, null, 0.016f) }
        carry(puppet, susp, rig.x(susp), rig.y(susp), rig.z(susp), at)
        assertTrue(at[1] > rig.y(susp) + 0.1f && at[1] < rig.y(susp) + 0.15f, "The wheel is at ${at[1]}")
        assertTrue(springLength("fl") < rest - 0.08f, "The spring is ${springLength("fl")} long, at rest $rest")
        assertEquals(rest, springLength("br"), 0.01f)

        // A wheel in the air hangs down.
        pose.wheels[0] = -Chassis.SAG
        repeat(60) { puppet.update(session.race, kart, pose, null, 0.016f) }
        assertTrue(springLength("fl") > rest + 0.03f, "The spring is ${springLength("fl")} long, at rest $rest")
    }

    @Test
    fun handsHoldTheSteeringWheel() {
        val rig = rig(1)
        val session = RaceSession(Race(Tracks.donutHills().track, kartCount = 1))
        val puppet = KartPuppet(rig, 1)
        repeat(60 * 6) {
            session.setPlayerInput(0, steer = 1f, boost = false)
            session.advance(1f / 60f)
            puppet.update(session.race, session.race.karts[0], session.poses[0], null, 1f / 60f)
        }
        val hand = rig.point("hand_l")
        val onWheel = FloatArray(3)
        val onArm = FloatArray(3)
        carry(puppet, rig.bone("steering"), hand[0], hand[1], hand[2], onWheel)
        carry(puppet, rig.bone("d_fore_l"), hand[0], hand[1], hand[2], onArm)
        assertTrue(length(onWheel[0] - onArm[0], onWheel[1] - onArm[1], onWheel[2] - onArm[2]) < 0.03f, "The hand let go")
        // Steering right turns the wheel clockwise for the driver: the left hand goes up.
        assertTrue(onWheel[1] > hand[1] + 0.1f, "The left hand is at ${onWheel[1]}, at rest ${hand[1]}")
    }

    @Test
    fun aHonkIsHeard() {
        val puppet = KartPuppet(rig(2), 2)
        puppet.on(EventType.HONK)
    }

    private fun carry(puppet: KartPuppet, bone: Int, x: Float, y: Float, z: Float, out: FloatArray) {
        val m = puppet.matrices
        val o = bone * 16
        for (row in 0..2) out[row] = m[o + row] * x + m[o + 4 + row] * y + m[o + 8 + row] * z + m[o + 12 + row]
    }
}
