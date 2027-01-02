package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChassisTest {
    private val flat = Track("flat", floatArrayOf(0f, 0f, 0f, 200f, 0f, 400f, -80f, 480f, -160f, 400f, -160f, 0f, -80f, -80f), 8.5f)

    private fun driving(track: Track = flat, seconds: Int = 6): Race {
        val race = Race(track, kartCount = 1)
        repeat(60 * seconds) { race.step() }
        return race
    }

    @Test
    fun aKartAtRestStandsStill() {
        val race = Race(flat, kartCount = 1)
        repeat(60 * 2) { race.step() }
        val kart = race.karts[0]
        assertEquals(0f, kart.height)
        assertTrue(abs(kart.riseSpeed) < 0.02f, "Bobs at ${kart.riseSpeed}")
        assertTrue(abs(kart.nose) < 0.02f && abs(kart.roll) < 0.02f)
        assertTrue(abs(kart.press - 1f) < 0.05f)
    }

    @Test
    fun twoWheelsOnTheKerbLeanTheKart() {
        val race = driving()
        val kart = race.karts[0]
        KartPhysics.place(kart, flat, 60f, flat.halfWidth - 0.3f)
        KartPhysics.setSpeed(kart, 20f)
        var hardest = 0f
        repeat(12) { race.step(); hardest = maxOf(hardest, kart.jolt) }
        assertTrue(kart.wheelGround[0] > kart.wheelGround[1] + 0.05f, "The left wheel is not on the kerb")
        assertTrue(kart.roll > 0.02f, "Leans ${kart.roll}")
        assertTrue(hardest > 2f, "The kerb is not felt: $hardest")
    }

    @Test
    fun speedingUpLiftsTheNose() {
        val race = Race(flat, kartCount = 1)
        var highest = 0f
        repeat(60 * 4) { race.step(); highest = maxOf(highest, race.karts[0].nose) }
        assertTrue(highest > 0.02f, "Nose at $highest")
    }

    @Test
    fun noSteeringInTheAir() {
        fun turn(above: Float): Float {
            val race = driving()
            val kart = race.karts[0]
            KartPhysics.place(kart, flat, 60f, 0f)
            KartPhysics.setSpeed(kart, 25f)
            Chassis.rest(kart, above)
            race.inputs[0].set(1f, boost = false, honk = false)
            val before = kart.yaw
            repeat(15) { race.step() }
            return abs(wrapAngle(kart.yaw - before))
        }
        assertTrue(turn(4f) < turn(0f) * 0.4f, "${turn(4f)} in the air, ${turn(0f)} on the road")
    }

    @Test
    fun aLandingPressesTheSpringsTogether() {
        val race = driving()
        val kart = race.karts[0]
        KartPhysics.place(kart, flat, 60f, 0f)
        KartPhysics.setSpeed(kart, 25f)
        Chassis.rest(kart, 2f)
        var most = 0f
        var hardest = 0f
        repeat(60) { race.step(); most = maxOf(most, kart.wheelUp[0]); hardest = maxOf(hardest, kart.jolt) }
        assertTrue(most > 0.1f, "Springs moved $most")
        assertTrue(hardest > 4f, "Landed with $hardest")
        assertEquals(0f, kart.height, "Still bounces after a second")
    }
}
