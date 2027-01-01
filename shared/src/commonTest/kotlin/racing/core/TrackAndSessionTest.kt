package racing.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackAndSessionTest {
    private val layout = Tracks.donutHills()
    private val track = layout.track

    @Test
    fun samplesAreEvenlySpacedAndTheLoopCloses() {
        for (i in 0 until track.count) {
            val n = track.wrap(i + 1)
            val dx = track.x[n] - track.x[i]
            val dz = track.z[n] - track.z[i]
            assertTrue(abs(sqrt(dx * dx + dz * dz) - track.step) < 0.1f, "Gap at $i")
        }
    }

    @Test
    fun theRoadNeverFoldsOrTouchesItself() {
        for (i in 0 until track.count) {
            assertTrue(abs(track.curvature(i)) * track.halfWidth < 0.75f, "Turn too tight at $i: ${track.curvature(i)}")
            for (j in 0 until track.count) {
                val apart = minOf(abs(i - j), track.count - abs(i - j)) * track.step
                if (apart < 80f) continue
                val dx = track.x[i] - track.x[j]
                val dz = track.z[i] - track.z[j]
                assertTrue(sqrt(dx * dx + dz * dz) > track.halfWidth * 2 + 20f, "Road touches itself at $i and $j")
            }
        }
    }

    @Test
    fun leftIsPositive() {
        val i = 10
        val px = track.x[i] + track.dirZ[i] * 2f
        val pz = track.z[i] - track.dirX[i] * 2f
        assertTrue(abs(track.offsetAt(px, pz, i) - 2f) < 0.01f)
    }

    @Test
    fun sceneryKeepsOffTheRoad() {
        val standing = setOf(PropKind.TREE_GREEN, PropKind.TREE_LIME, PropKind.ICE_CREAM, PropKind.CUPCAKE, PropKind.HILL)
        for (prop in layout.props) {
            if (prop.kind !in standing) continue
            val away = (0 until track.count).minOf { i ->
                val dx = prop.x - track.shape.x[i]
                val dz = prop.z - track.shape.z[i]
                sqrt(dx * dx + dz * dz)
            }
            val reach = if (prop.kind == PropKind.HILL) prop.scale * Tracks.HILL_RADIUS else 1f
            assertTrue(away > track.halfWidth + reach, "${prop.kind} is on the road")
        }
        assertTrue(layout.props.size > 80)
    }

    @Test
    fun raceRunsTheSameAtAnyFrameRate() {
        fun place(frame: Float): Float {
            val session = RaceSession(Race(track, seed = 4, playerIds = emptySet()))
            var steps = 0f
            while (steps < 20f) { session.advance(frame); steps += frame }
            return session.race.karts[3].travelled
        }
        assertTrue(abs(place(1f / 120f) - place(1f / 45f)) < 1f)
    }

    @Test
    fun aQuickHonkIsNeverLost() {
        val session = RaceSession(Race(track))
        session.advance(0.1f)
        while (session.race.phase == Phase.COUNTDOWN) session.advance(0.1f)
        session.setPlayerInput(0, 0f, boost = false, honk = true)
        session.advance(0.001f)
        session.setPlayerInput(0, 0f, boost = false, honk = false)
        session.advance(0.02f)
        assertEquals(1, session.race.karts[0].stats.honks)
    }

    @Test
    fun aLongPauseDoesNotSkipTheRaceAhead() {
        val session = RaceSession(Race(track))
        session.advance(600f)
        assertEquals(Phase.COUNTDOWN, session.race.phase)
    }

    @Test
    fun everyTriangleFacesItsNormal() {
        val g = TrackGeometry(track)
        assertEquals(g.positions.size / 3, g.colours.size / 4)
        for (t in g.indices.indices step 3) {
            val a = g.indices[t] * 3
            val b = g.indices[t + 1] * 3
            val c = g.indices[t + 2] * 3
            val p = g.positions
            val u = FloatArray(3) { p[b + it] - p[a + it] }
            val v = FloatArray(3) { p[c + it] - p[a + it] }
            val n = g.normals
            val facing = (u[1] * v[2] - u[2] * v[1]) * n[a] + (u[2] * v[0] - u[0] * v[2]) * n[a + 1] + (u[0] * v[1] - u[1] * v[0]) * n[a + 2]
            assertTrue(facing > 0f, "Triangle ${t / 3} is inside out at ${p[a]} ${p[a + 1]} ${p[a + 2]}")
        }
        println("Track corners ${g.positions.size / 3}")
    }

    @Test
    fun noTwoSurfacesAreCloseEnoughToFlicker() {
        // Straight above each road sample there must be exactly one surface, far from the field below.
        val g = TrackGeometry(track)
        val p = g.positions
        for (s in 3 until track.count step 29) {
            // Near a loop the two ends of the loop lie next to each other.
            if ((-10..10).any { track.isLoop(track.wrap(s + it)) }) continue
            val px = track.shape.x[s] + track.dirZ[s] * 1.3f + track.dirX[s] * 0.7f
            val pz = track.shape.z[s] - track.dirX[s] * 1.3f + track.dirZ[s] * 0.7f
            val heights = mutableListOf<Float>()
            for (t in g.indices.indices step 3) {
                val (a, b, c) = List(3) { g.indices[t + it] * 3 }
                fun side(i: Int, j: Int) = (p[j] - p[i]) * (pz - p[i + 2]) - (p[j + 2] - p[i + 2]) * (px - p[i])
                val d = listOf(side(a, b), side(b, c), side(c, a))
                if (d.all { it > 0f } || d.all { it < 0f }) heights += p[a + 1]
            }
            heights.sort()
            assertEquals(2, heights.size, "Surfaces at sample $s: $heights")
            assertTrue(heights[1] - heights[0] > 0.8f, "$heights")
        }
    }

    @Test
    fun theTrackIsLongEnoughForARealRace() {
        println("Track length ${track.length}, tightest turn ${1f / (0 until track.count).maxOf { abs(track.curvature(it)) }} m, props ${layout.props.size}")
        assertTrue(track.length > 1200f)
    }
}
