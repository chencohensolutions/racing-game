package racing.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReliefTest {
    private val track = Tracks.donutHills().track
    private val shape = track.shape

    @Test
    fun theRealRoadClosesAndHasNoGaps() {
        assertTrue(abs(shape.gapX) < 0.3f && abs(shape.gapZ) < 0.3f, "gap ${shape.gapX} ${shape.gapZ}")
        for (i in 0 until track.count) {
            val j = track.wrap(i + 1)
            val dx = shape.x[j] - shape.x[i]; val dy = shape.y[j] - shape.y[i]; val dz = shape.z[j] - shape.z[i]
            assertTrue(sqrt(dx * dx + dy * dy + dz * dz) < track.step * 1.4f, "gap at $i")
        }
    }

    @Test
    fun separatePiecesOfRoadStayApart() {
        for ((x, z, name) in listOf(Triple(track.x, track.z, "plan"), Triple(shape.x, shape.z, "road"))) {
            var least = Float.MAX_VALUE
            var where = ""
            for (i in 0 until track.count) for (j in i + 1 until track.count) {
                val apart = minOf(j - i, track.count - j + i) * track.step
                if (apart < 150f) continue
                val d = sqrt((x[i] - x[j]) * (x[i] - x[j]) + (z[i] - z[j]) * (z[i] - z[j]))
                if (d < least) { least = d; where = "${i * track.step} and ${j * track.step}" }
            }
            println("$name: length ${track.length}, closest $least at $where")
            assertTrue(least > 48f, "$name: $least at $where")
        }
    }

    @Test
    fun placesOnThePlanLandOnTheRoad() {
        val m = FloatArray(16)
        for (i in 0 until track.count) {
            track.toWorld(track.x[i] + track.dirZ[i] * 5f, 1f, track.z[i] - track.dirX[i] * 5f, i, m)
            val k = i * 3
            val d = abs(m[12] - shape.x[i] - shape.left[k] * 5f - shape.up[k]) + abs(m[13] - shape.y[i] - shape.left[k + 1] * 5f - shape.up[k + 1]) +
                abs(m[14] - shape.z[i] - shape.left[k + 2] * 5f - shape.up[k + 2])
            assertTrue(d < 0.05f, "off by $d at $i")
            for (a in 0..2) for (b in 0..2) {
                val dot = m[a * 4] * m[b * 4] + m[a * 4 + 1] * m[b * 4 + 1] + m[a * 4 + 2] * m[b * 4 + 2]
                assertEquals(if (a == b) 1f else 0f, dot, 0.01f)
            }
        }
    }

    @Test
    fun loopsGoUpsideDownAndJumpsFly() {
        assertTrue((0 until track.count).any { shape.up[it * 3 + 1] < -0.9f })
        val race = Race(track, kartCount = 1, laps = 1, playerIds = emptySet())
        var airs = 0
        var highest = 0f
        var steps = 0
        while (race.phase != Phase.FINISHED && steps++ < 60 * 200) {
            race.step()
            highest = maxOf(highest, race.karts[0].height)
            for (k in 0 until race.events.size) if (race.events.type(k) == EventType.BIG_AIR) airs++
            race.events.clear()
        }
        println("one lap ${race.time} s, big airs $airs, highest $highest, walls ${race.karts[0].stats.wallHits}")
        assertEquals(Phase.FINISHED, race.phase)
        assertTrue(airs >= 2)
    }
}
