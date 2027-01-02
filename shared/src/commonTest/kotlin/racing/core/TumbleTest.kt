package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TumbleTest {
    private fun sliding(speed: Float) = Kart(0).apply {
        body = 0f
        vx = speed
    }

    /** How far it turns until it has lost its speed. */
    private fun turned(speed: Float): Float {
        val kart = sliding(speed)
        if (!Tumble.trip(kart)) return 0f
        var most = 0f
        repeat(60 * 3) {
            Tumble.step(kart, 1f, Race.STEP)
            most = maxOf(most, abs(kart.roll))
        }
        return most
    }

    @Test
    fun theFasterItSlidesTheMoreItRolls() {
        assertEquals(0f, turned(5f))
        assertTrue(turned(11f) > 1.2f, "Only ${turned(11f)}")
        assertTrue(turned(18f) > turned(11f))
    }

    @Test
    fun itRollsToTheSideItSlidesTo() {
        val kart = sliding(12f)
        Tumble.trip(kart)
        assertTrue(kart.rollSpeed < 0f, "Sliding to the left, the right side goes up")
    }

    @Test
    fun itComesToRestOnTheGround() {
        for (speed in 9..20) {
            val kart = sliding(speed.toFloat())
            if (!Tumble.trip(kart)) continue
            repeat(60 * 5) { Tumble.step(kart, 1f, Race.STEP) }
            assertTrue(abs(kart.riseSpeed) < 0.6f && abs(kart.rollSpeed) < 0.6f, "Still moves at $speed")
            assertEquals(kart.ground + Tumble.support(kart.roll, 1f), kart.middle, 0.05f)
            assertTrue(abs(kart.vx) < 1f)
        }
    }

    @Test
    fun tumblingGivesNoSpeed() {
        val kart = sliding(15f)
        kart.vz = 30f
        assertTrue(Tumble.trip(kart))
        repeat(120) {
            Tumble.step(kart, 1f, Race.STEP)
            assertFalse(abs(kart.vx) > 15f || abs(kart.vz) > 30.5f, "Now at ${kart.vx}, ${kart.vz}")
        }
    }
}
