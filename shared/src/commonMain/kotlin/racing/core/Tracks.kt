package racing.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class PropKind { TREE_GREEN, TREE_LIME, CLOUD, DONUT_ARCH, HILL, ICE_CREAM, CUPCAKE }

/** One piece of scenery. [yaw] turns it around the vertical axis, in radians. */
class Prop(val kind: PropKind, val x: Float, val y: Float, val z: Float, val yaw: Float, val scale: Float)

/** A track with everything around it. [city] is only there for a race through real streets. */
class TrackLayout(val track: Track, val props: List<Prop>, val city: City? = null) {
    /** The road and the ground around it. */
    val ground: Mesh by lazy { if (city == null) TrackGeometry(track) else CityGround(track, city) }

    /** The houses of a city. */
    val blocks: List<CityBlock> by lazy { city?.let { CityGeometry(it).blocks }.orEmpty() }

    /** Does the heavy work for [ground] and [blocks] now. Call it on a thread that doesn't draw. */
    fun prepare() {
        ground
        blocks
    }
}

object Tracks {
    private const val ARCH_SCALE = 1.5f
    private const val LOOP_RADIUS = 15f
    private const val LOOP_SHIFT = 22.5f

    /** How wide the hill model is at scale 1. */
    const val HILL_RADIUS = 1.5f

    /** The first track: hills, jumps and two loops, past giant snacks. */
    fun donutHills(): TrackLayout {
        val track = Track(
            name = "Donut Hills",
            // The flat plan, see [Track]. Both loops are on exact straights, one going north and one going south.
            controlPoints = floatArrayOf(
                0f, 0f,
                0f, 90f,
                0f, 170f,
                0f, 276f,
                0f, 346f,
                -12f, 411f,
                -60f, 453f,
                -115f, 438f,
                -142f, 394f,
                -187f, 374f,
                -234f, 380f,
                -266f, 358f,
                -275f, 316f,
                -275f, 251f,
                -275f, 145f,
                -275f, 70f,
                -257f, 20f,
                -205f, 2f,
                -150f, 32f,
                -95f, 42f,
                -60f, 5f,
                -85f, -45f,
                -145f, -55f,
                -200f, -75f,
                -215f, -130f,
                -165f, -170f,
                -105f, -157f,
                -50f, -165f,
                -8f, -135f,
                0f, -70f,
            ),
            halfWidth = 8.5f,
            reliefs = listOf(
                Jump(at = 78f, rise = 26f, fall = 18f, height = 3.4f),
                Loop(at = 172f, radius = LOOP_RADIUS, shift = LOOP_SHIFT),
                Hill(at = 308f, length = 110f, height = 8f),
                Hill(at = 456f, length = 100f, height = 6f),
                Loop(at = 842f, radius = LOOP_RADIUS, shift = LOOP_SHIFT),
                Jump(at = 958f, rise = 26f, fall = 18f, height = 3.4f),
                Hill(at = 1082f, length = 120f, height = 9f),
                Hill(at = 1262f, length = 100f, height = 5f),
                Hill(at = 1512f, length = 150f, height = 8f),
                Jump(at = 1860f, rise = 26f, fall = 18f, height = 3.4f),
            ),
        )
        return TrackLayout(track, scenery(track))
    }

    private fun scenery(track: Track): List<Prop> {
        val props = mutableListOf<Prop>()
        val random = GameRandom(7)

        fun beside(distance: Float, offset: Float, kind: PropKind, scale: Float, y: Float = 0f) {
            val i = track.indexAt(distance)
            val shape = track.shape
            if (!track.isOpen(i)) return
            val px = shape.x[i] + track.dirZ[i] * offset
            val pz = shape.z[i] - track.dirX[i] * offset
            if (kind != PropKind.DONUT_ARCH && !clearOfRoad(track, px, pz, 2.5f * scale)) return
            val yaw = atan2(track.dirX[i], track.dirZ[i])
            val distance = if (offset < 0f) -offset else offset
            props += Prop(kind, px, y + TrackGeometry.groundHeight(distance - track.halfWidth, shape.y[i]) - if (offset == 0f) 0f else 0.2f, pz, yaw, scale)
        }

        beside(14f, 0f, PropKind.DONUT_ARCH, ARCH_SCALE)
        beside(track.length * 0.36f, 0f, PropKind.DONUT_ARCH, ARCH_SCALE)
        beside(track.length * 0.7f, 0f, PropKind.DONUT_ARCH, ARCH_SCALE)

        var d = 6f
        while (d < track.length) {
            for (side in intArrayOf(-1, 1)) {
                val kind = when (random.nextInt(12)) {
                    0 -> PropKind.ICE_CREAM
                    1 -> PropKind.CUPCAKE
                    in 2..6 -> PropKind.TREE_LIME
                    else -> PropKind.TREE_GREEN
                }
                beside(d + random.next() * 8f, side * (track.halfWidth + Track.GRASS_WIDTH + 2.5f + random.next() * 12f), kind, 0.9f + random.next() * 0.7f)
            }
            d += 17f
        }
        for (k in 0 until 16) {
            val angle = k / 16f * TWO_PI
            val scale = 34f + random.next() * 26f
            var distance = 190f
            do {
                distance += 10f
                val px = track.middleX + sin(angle) * distance
                val pz = track.middleZ + cos(angle) * distance
                val clear = clearOfRoad(track, px, pz, HILL_RADIUS * scale + 15f)
                if (clear) props += Prop(PropKind.HILL, px, TrackGeometry.FIELD_Y, pz, 0f, scale)
            } while (!clear)
        }
        for (k in 0 until 12) {
            val angle = (k + 0.5f) / 12f * TWO_PI
            props += Prop(
                PropKind.CLOUD,
                track.middleX + sin(angle) * 280f, 60f + random.next() * 30f, track.middleZ + cos(angle) * 280f,
                angle, 8f + random.next() * 5f,
            )
        }
        return props
    }

    private fun clearOfRoad(track: Track, px: Float, pz: Float, radius: Float): Boolean {
        val needed = track.halfWidth + 1.2f + radius
        for (i in 0 until track.count) {
            val dx = px - track.shape.x[i]
            val dz = pz - track.shape.z[i]
            if (dx * dx + dz * dz <= needed * needed) return false
        }
        return true
    }
}
