package racing.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class PropKind { TREE_GREEN, TREE_LIME, CLOUD, DONUT_ARCH, HILL, ICE_CREAM, CUPCAKE }

/** One piece of scenery. [yaw] turns it around the vertical axis, in radians. */
class Prop(val kind: PropKind, val x: Float, val y: Float, val z: Float, val yaw: Float, val scale: Float)

class TrackLayout(val track: Track, val props: List<Prop>)

object Tracks {
    private const val MIDDLE_X = -58f
    private const val MIDDLE_Z = 22f

    /** How wide the hill model is at scale 1. */
    const val HILL_RADIUS = 1.5f

    /** The first track: a flat loop through green hills, past giant snacks. */
    fun donutHills(): TrackLayout {
        val track = Track(
            name = "Donut Hills",
            controlPoints = floatArrayOf(
                0f, 0f,
                0f, 60f,
                -12f, 110f,
                -58f, 130f,
                -96f, 104f,
                -88f, 62f,
                -50f, 42f,
                -58f, 4f,
                -104f, -8f,
                -122f, -52f,
                -84f, -86f,
                -32f, -74f,
                -6f, -46f,
            ),
            halfWidth = 6.5f,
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
            props += Prop(kind, px, y, pz, yaw, scale)
        }

        beside(14f, 0f, PropKind.DONUT_ARCH, 1f)
        beside(track.length * 0.55f, 0f, PropKind.DONUT_ARCH, 1f)

        var d = 6f
        while (d < track.length) {
            for (side in intArrayOf(-1, 1)) {
                val kind = when (random.nextInt(12)) {
                    0 -> PropKind.ICE_CREAM
                    1 -> PropKind.CUPCAKE
                    in 2..6 -> PropKind.TREE_LIME
                    else -> PropKind.TREE_GREEN
                }
                beside(d + random.next() * 8f, side * (track.halfWidth + 5f + random.next() * 12f), kind, 0.9f + random.next() * 0.7f)
            }
            d += 13f
        }
        for (k in 0 until 16) {
            val angle = k / 16f * TWO_PI
            val scale = 34f + random.next() * 26f
            var distance = 120f
            do {
                distance += 10f
                val px = MIDDLE_X + sin(angle) * distance
                val pz = MIDDLE_Z + cos(angle) * distance
                val clear = clearOfRoad(track, px, pz, HILL_RADIUS * scale + 15f)
                if (clear) props += Prop(PropKind.HILL, px, 0f, pz, 0f, scale)
            } while (!clear)
        }
        for (k in 0 until 12) {
            val angle = (k + 0.5f) / 12f * TWO_PI
            props += Prop(
                PropKind.CLOUD,
                MIDDLE_X + sin(angle) * 170f, 48f + random.next() * 22f, MIDDLE_Z + cos(angle) * 170f,
                angle, 5f + random.next() * 4f,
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
