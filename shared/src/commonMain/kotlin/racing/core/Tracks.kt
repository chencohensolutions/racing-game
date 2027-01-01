package racing.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class PropKind { TREE_GREEN, TREE_LIME, CLOUD, DONUT_ARCH, HILL, ICE_CREAM, CUPCAKE }

/** One piece of scenery. [yaw] turns it around the vertical axis, in radians. */
class Prop(val kind: PropKind, val x: Float, val y: Float, val z: Float, val yaw: Float, val scale: Float)

class TrackLayout(val track: Track, val props: List<Prop>)

object Tracks {
    internal const val MIDDLE_X = -131f
    private const val ARCH_SCALE = 1.5f
    internal const val MIDDLE_Z = 20f

    /** How wide the hill model is at scale 1. */
    const val HILL_RADIUS = 1.5f

    /** The first track: a long flat loop through green hills, past giant snacks. */
    fun donutHills(): TrackLayout {
        val track = Track(
            name = "Donut Hills",
            controlPoints = floatArrayOf(
                0f, 0f,
                0f, 90f,
                -6f, 160f,
                -50f, 205f,
                -105f, 190f,
                -129f, 143f,
                -167f, 115f,
                -215f, 125f,
                -262f, 95f,
                -255f, 40f,
                -205f, 12f,
                -150f, 35f,
                -95f, 45f,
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
        )
        return TrackLayout(track, scenery(track))
    }

    private fun scenery(track: Track): List<Prop> {
        val props = mutableListOf<Prop>()
        val random = GameRandom(7)

        fun beside(distance: Float, offset: Float, kind: PropKind, scale: Float, y: Float = 0f) {
            val i = track.indexAt(distance)
            val px = track.x[i] + track.dirZ[i] * offset
            val pz = track.z[i] - track.dirX[i] * offset
            if (kind != PropKind.DONUT_ARCH && !clearOfRoad(track, px, pz, 2.5f * scale)) return
            val yaw = atan2(track.dirX[i], track.dirZ[i])
            val distance = if (offset < 0f) -offset else offset
            props += Prop(kind, px, y + TrackGeometry.groundHeight(distance - track.halfWidth) - if (offset == 0f) 0f else 0.2f, pz, yaw, scale)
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
                val px = MIDDLE_X + sin(angle) * distance
                val pz = MIDDLE_Z + cos(angle) * distance
                val clear = clearOfRoad(track, px, pz, HILL_RADIUS * scale + 15f)
                if (clear) props += Prop(PropKind.HILL, px, TrackGeometry.FIELD_Y, pz, 0f, scale)
            } while (!clear)
        }
        for (k in 0 until 12) {
            val angle = (k + 0.5f) / 12f * TWO_PI
            props += Prop(
                PropKind.CLOUD,
                MIDDLE_X + sin(angle) * 280f, 60f + random.next() * 30f, MIDDLE_Z + cos(angle) * 280f,
                angle, 8f + random.next() * 5f,
            )
        }
        return props
    }

    private fun clearOfRoad(track: Track, px: Float, pz: Float, radius: Float): Boolean {
        val i = track.nearest(px, pz, -1)
        val dx = px - track.x[i]
        val dz = pz - track.z[i]
        val needed = track.halfWidth + 1.2f + radius
        return dx * dx + dz * dz > needed * needed
    }
}
