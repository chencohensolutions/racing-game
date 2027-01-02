package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** A straight piece of street in game metres. [onLap] is true when the race goes along it. */
class TownStreet(val name: String?, val x1: Float, val z1: Float, val x2: Float, val z2: Float, val halfWidth: Float, val onLap: Boolean)

/**
 * Open streets: karts can drive anywhere, houses are in the way, and the race goes from one [gates] to the next.
 * Everything a kart asks for 60 times a second is here, so these parts create no garbage.
 */
class Town internal constructor(
    val streets: List<TownStreet>,
    private val walls: List<FloatArray>,
    /** Samples of the track where the checkpoints are. The first is the start line. */
    val gates: IntArray,
) {
    private val streetGrid = Grid(16f, streets.size, { i, reach ->
        val s = streets[i]
        val wide = s.halfWidth + BESIDE
        reach(minOf(s.x1, s.x2) - wide, minOf(s.z1, s.z2) - wide, maxOf(s.x1, s.x2) + wide, maxOf(s.z1, s.z2) + wide)
    })
    private val wallGrid = Grid(12f, walls.size, { i, reach ->
        val w = walls[i]
        reach(low(w, 0) - KART_SIZE, low(w, 1) - KART_SIZE, high(w, 0) + KART_SIZE, high(w, 1) + KART_SIZE)
    })

    /** The direction out of the wall that [hitsWall] found, and how far to go. */
    internal var outX = 0f; private set
    internal var outZ = 0f; private set
    internal var depth = 0f; private set

    /** True when something round with this [radius], up to [KART_SIZE], touches a house. */
    internal fun hitsWall(px: Float, pz: Float, radius: Float = KART_SIZE): Boolean {
        depth = 0f
        val cell = wallGrid.cellAt(px, pz)
        if (cell < 0) return false
        for (k in wallGrid.starts[cell] until wallGrid.starts[cell + 1]) {
            val wall = walls[wallGrid.things[k]]
            var best = Float.MAX_VALUE
            var nx = 0f
            var nz = 0f
            val n = wall.size
            for (i in 0 until n step 2) {
                val ax = wall[i]; val az = wall[i + 1]
                val dx = wall[(i + 2) % n] - ax
                val dz = wall[(i + 3) % n] - az
                val size = dx * dx + dz * dz
                val t = if (size == 0f) 0f else (((px - ax) * dx + (pz - az) * dz) / size).coerceIn(0f, 1f)
                val ex = px - ax - dx * t
                val ez = pz - az - dz * t
                val d = ex * ex + ez * ez
                if (d < best) { best = d; nx = ex; nz = ez }
            }
            val away = sqrt(best)
            val inside = isInside(wall, px, pz)
            val deep = if (inside) radius + away else radius - away
            if (deep <= depth || away < 1e-4f) continue
            depth = deep
            val side = if (inside) -1f else 1f
            outX = nx / away * side
            outZ = nz / away * side
        }
        return depth > 0f
    }

    /** The street under a place that runs most like [yaw], forwards or backwards, or -1. [beside] counts as well, such as a pavement. */
    internal fun streetAt(px: Float, pz: Float, yaw: Float, beside: Float = 0f): Int {
        var best = -1
        var closest = Float.MAX_VALUE
        val cell = streetGrid.cellAt(px, pz)
        if (cell < 0) return -1
        for (k in streetGrid.starts[cell] until streetGrid.starts[cell + 1]) {
            val i = streetGrid.things[k]
            val s = streets[i]
            if (distanceToLine(px, pz, s.x1, s.z1, s.x2, s.z2) > s.halfWidth + beside) continue
            val off = abs(offLine(i, yaw))
            if (off < closest) { closest = off; best = i }
        }
        return best
    }

    /** Metres from a place to the edge of the closest street. Below 0 on a street, and large where none is near. */
    internal fun edgeAt(px: Float, pz: Float): Float {
        var best = BESIDE
        val cell = streetGrid.cellAt(px, pz)
        if (cell < 0) return best
        for (k in streetGrid.starts[cell] until streetGrid.starts[cell + 1]) {
            val s = streets[streetGrid.things[k]]
            best = minOf(best, distanceToLine(px, pz, s.x1, s.z1, s.x2, s.z2) - s.halfWidth)
            if (best < -1f) return best
        }
        return best
    }

    internal fun isStreet(px: Float, pz: Float, beside: Float): Boolean = streetAt(px, pz, 0f, beside) >= 0

    /** How far to turn from [yaw] to drive along a street, whichever way is closer. */
    internal fun offLine(street: Int, yaw: Float): Float {
        val s = streets[street]
        val along = wrapAngle(atan2(s.x2 - s.x1, s.z2 - s.z1) - yaw)
        return if (abs(along) <= PI_F / 2) along else wrapAngle(along + PI_F)
    }

    /** Name of the street at a place, for someone who drives towards [yaw]. */
    fun nameAt(px: Float, pz: Float, yaw: Float): String? = streetAt(px, pz, yaw, 3f).let { if (it < 0) null else streets[it].name }

    /** Awnings, columns and giant food in front of the houses. Karts drive under them, but a camera there would see nothing else. */
    internal var shopFronts: List<FloatArray> = emptyList()
        set(value) {
            field = value
            frontGrid = Grid(12f, value.size, { i, reach -> reach(low(value[i], 0), low(value[i], 1), high(value[i], 0), high(value[i], 1)) })
        }
    private var frontGrid: Grid? = null

    /** True when a camera here would look at the inside of a house, or of something on its wall. */
    fun isInHouse(px: Float, pz: Float): Boolean {
        if (hitsWall(px, pz, 0.8f)) return true
        val grid = frontGrid ?: return false
        val cell = grid.cellAt(px, pz)
        if (cell < 0) return false
        for (k in grid.starts[cell] until grid.starts[cell + 1]) if (isInside(shopFronts[grid.things[k]], px, pz)) return true
        return false
    }

    /** The direction with the most free ground, and of equal ones the closest to [yaw]. */
    internal fun wayOut(px: Float, pz: Float, yaw: Float): Float {
        var best = yaw
        var most = -1f
        for (k in 0 until 16) {
            // 0, 1, -1, 2, -2 and so on, so the closest ones come first.
            val turn = (if (k % 2 == 1) (k + 1) / 2 else -k / 2) * PI_F / 8
            val dx = sin(yaw + turn)
            val dz = cos(yaw + turn)
            var free = 2f
            while (free < 20f && !hitsWall(px + dx * free, pz + dz * free)) free += 1.5f
            if (free > most) { most = free; best = yaw + turn }
        }
        return wrapAngle(best)
    }

    /** Number of the next checkpoint for a kart, from 0 to the number of [gates]. */
    fun nextGate(kart: Kart): Int = (kart.passed + 1).mod(gates.size)

    /** Metres from the start line to a gate. Gates count on and on, lap after lap. */
    internal fun distanceOf(gate: Int, track: Track): Float {
        val lap = gate.floorDiv(gates.size)
        return track.length * lap + gates[gate - lap * gates.size] * track.step
    }

    /** Things sorted into squares once, then found without looking at the others. */
    private class Grid(private val cell: Float, count: Int, box: (Int, (Float, Float, Float, Float) -> Unit) -> Unit) {
        private var left = Float.MAX_VALUE
        private var top = Float.MAX_VALUE
        private val columns: Int
        private val rows: Int
        val starts: IntArray
        val things: IntArray

        init {
            val boxes = FloatArray(count * 4)
            var right = -Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            for (i in 0 until count) box(i) { x1, z1, x2, z2 ->
                boxes[i * 4] = x1; boxes[i * 4 + 1] = z1; boxes[i * 4 + 2] = x2; boxes[i * 4 + 3] = z2
                left = minOf(left, x1); top = minOf(top, z1); right = maxOf(right, x2); bottom = maxOf(bottom, z2)
            }
            columns = if (count == 0) 0 else floor((right - left) / cell).toInt() + 1
            rows = if (count == 0) 0 else floor((bottom - top) / cell).toInt() + 1
            starts = IntArray(columns * rows + 1)
            fun each(see: (Int, Int) -> Unit) {
                for (i in 0 until count) {
                    for (c in ((boxes[i * 4] - left) / cell).toInt()..((boxes[i * 4 + 2] - left) / cell).toInt())
                        for (r in ((boxes[i * 4 + 1] - top) / cell).toInt()..((boxes[i * 4 + 3] - top) / cell).toInt()) see(i, r * columns + c)
                }
            }
            each { _, at -> starts[at + 1]++ }
            for (k in 1 until starts.size) starts[k] += starts[k - 1]
            things = IntArray(starts.last())
            val next = starts.copyOf()
            each { i, at -> things[next[at]++] = i }
        }

        fun cellAt(x: Float, z: Float): Int {
            if (columns == 0 || x < left || z < top) return -1
            val c = ((x - left) / cell).toInt()
            val r = ((z - top) / cell).toInt()
            return if (c >= columns || r >= rows) -1 else r * columns + c
        }
    }

    companion object {
        /** How far beside a street it is still found. */
        private const val BESIDE = 5f

        /** From the middle of a kart to its outside. */
        internal const val KART_SIZE = 1.5f

        /** How far beside the lap a checkpoint still counts. It is as wide as the free ground between the houses. */
        internal const val GATE_HALF = 12f

        private fun low(shape: FloatArray, axis: Int): Float { var v = Float.MAX_VALUE; for (k in axis until shape.size step 2) v = minOf(v, shape[k]); return v }
        private fun high(shape: FloatArray, axis: Int): Float { var v = -Float.MAX_VALUE; for (k in axis until shape.size step 2) v = maxOf(v, shape[k]); return v }
    }
}

/** How karts drive in a [Town]. The rest is in [KartPhysics]. */
internal object TownDriving {
    /** Metres from the line of the lap. Further away, a kart is on another street. */
    private const val ON_LAP = 14f

    /** Further from the lap, a kart is taken back. */
    private const val TOO_FAR = 170f

    /** What a kart can drive up without a ramp. */
    const val STEP_UP = 0.7f

    fun follow(kart: Kart, track: Track, town: Town) {
        var i = track.nearest(kart.x, kart.z, kart.sample)
        if (away(kart, track, i) > ON_LAP) i = track.nearest(kart.x, kart.z, -1)
        kart.sample = i
        val lost = away(kart, track, i)
        kart.astray = lost > ON_LAP
        val ahead = atan2(track.dirX[i], track.dirZ[i])
        val off = wrapAngle(ahead - kart.yaw)
        kart.roadYaw = when {
            // A kart that whirls around ends up in the right direction.
            !kart.astray && (abs(off) < FOLLOWS || kart.swirling || kart.recovering || kart.isOut) -> ahead
            else -> {
                val street = town.streetAt(kart.x, kart.z, kart.yaw)
                val turn = if (street < 0) 0f else town.offLine(street, kart.yaw)
                wrapAngle(kart.yaw + if (abs(turn) < FOLLOWS) turn else 0f)
            }
        }
    }

    private const val FOLLOWS = 0.9f

    fun isTooFar(kart: Kart, track: Track) = kart.astray && away(kart, track, kart.sample) > TOO_FAR

    private fun away(kart: Kart, track: Track, i: Int): Float {
        val dx = kart.x - track.x[i]
        val dz = kart.z - track.z[i]
        return sqrt(dx * dx + dz * dz)
    }

    /** Ramps stand on the road: karts drive up, fly off the end, and fall off the sides. */
    fun climb(kart: Kart, track: Track) {
        val before = kart.floor
        var now = track.rampAt(kart.x, kart.z, kart.sample)
        if (now - before - kart.height > STEP_UP) {
            // The side of a ramp is a wall.
            val i = kart.sample
            val side = if (track.offsetAt(kart.x, kart.z, i) < 0f) -1f else 1f
            val push = Track.RAMP_HALF + 0.05f - abs(track.offsetAt(kart.x, kart.z, i))
            val outX = track.dirZ[i] * side
            val outZ = -track.dirX[i] * side
            kart.x += outX * push
            kart.z += outZ * push
            val inward = -(kart.vx * outX + kart.vz * outZ)
            if (inward > 0f) {
                kart.vx += outX * inward * 1.2f
                kart.vz += outZ * inward * 1.2f
            }
            // Slide along it, so nobody gets stuck facing the ramp. Unless it drives the other way, it turns the way of the race.
            val ahead = atan2(track.dirX[i], track.dirZ[i])
            val off = wrapAngle(ahead - kart.yaw)
            val turn = if (abs(off) <= PI_F * 0.8f) off else wrapAngle(off + PI_F)
            if (!kart.swirling) kart.yaw = wrapAngle(kart.yaw + turn * 0.15f)
            now = 0f
        }
        // Along the ramp, the change is part of the slope. A sudden drop is a fall.
        if (before - now > STEP_UP || now - before > 0.3f) {
            kart.body += before - now
            for (w in kart.wheelGround.indices) kart.wheelGround[w] += before - now
        }
        kart.floor = now
    }

    /** Seconds in the same place at a wall, before the kart turns around by itself. */
    private const val JAMMED = 0.8f
    private const val TURN_AROUND = 0.9f

    fun bounceOffHouses(kart: Kart, town: Town, dt: Float, events: RaceEvents) {
        if (kart.leaving > 0f) {
            kart.leaving -= dt
            val off = wrapAngle(kart.wayOut - kart.yaw)
            kart.yaw = wrapAngle(kart.yaw + off * minOf(1f, 9f * dt))
            kart.spin = 0f
        }
        val fromX = kart.x - kart.jamX
        val fromZ = kart.z - kart.jamZ
        if (fromX * fromX + fromZ * fromZ > 9f) {
            kart.jamX = kart.x
            kart.jamZ = kart.z
            kart.jammed = 0f
        } else kart.jammed += dt
        if (!town.hitsWall(kart.x, kart.z)) return
        // Between two walls a kart would bounce from one to the other for ever.
        if (kart.jammed > JAMMED && kart.leaving <= 0f && !kart.swirling && !kart.isOut) {
            kart.jammed = 0f
            kart.leaving = TURN_AROUND
            kart.wayOut = town.wayOut(kart.x, kart.z, kart.yaw)
            town.hitsWall(kart.x, kart.z)
        }
        kart.x += town.outX * town.depth
        kart.z += town.outZ * town.depth
        val outward = -(kart.vx * town.outX + kart.vz * town.outZ)
        if (outward <= 0f) return
        kart.vx += town.outX * (outward * 1.35f + 1f)
        kart.vz += town.outZ * (outward * 1.35f + 1f)
        // Turn along the wall, to the side the kart is closest to facing.
        val along = atan2(-town.outZ, town.outX)
        val off = wrapAngle(along - kart.yaw)
        val turn = if (abs(off) <= PI_F / 2) off else wrapAngle(off + PI_F)
        if (!kart.swirling && kart.leaving <= 0f) kart.yaw = wrapAngle(kart.yaw + turn * 0.35f)
        if (kart.wallWait > 0f) return
        kart.wallWait = 0.35f
        kart.drift = 0
        kart.stats.wallHits++
        if (outward > 9f) kart.show(Face.DIZZY, 1f)
        events.add(EventType.WALL_HIT, kart.id)
    }

    /** Progress along the lap, which stops at the next checkpoint until the kart drives through it. */
    fun progress(kart: Kart, track: Track, town: Town, dt: Float, events: RaceEvents) {
        val lap = track.length
        val i = kart.sample
        val next = town.distanceOf(kart.passed + 1, track)
        if (!kart.astray && abs(track.offsetAt(kart.x, kart.z, i)) < Town.GATE_HALF) {
            // Same place on the loop as the last checkpoint, give or take less than half a lap.
            val from = town.distanceOf(kart.passed, track)
            var on = (track.distanceAt(kart.x, kart.z, i) - from) % lap
            if (on > lap / 2) on -= lap
            if (on < -lap / 2) on += lap
            val now = from + on
            // Through the checkpoint, or around it and back on the lap before the one after it: that counts too.
            // Only one at a time, so nobody cuts across the town.
            if (now >= next && now < maxOf(next + GATE_DEEP, town.distanceOf(kart.passed + 2, track) - GATE_DEEP)) {
                kart.passed++
                kart.travelled = now
                if (kart.passed > 0) events.add(EventType.CHECKPOINT, kart.id)
            } else {
                if (now < kart.travelled - 0.01f) kart.stats.backwardsSeconds += dt
                kart.travelled = minOf(now, next - 0.01f)
            }
        }
        if (kart.travelled > kart.furthest + 1f) {
            kart.furthest = kart.travelled
            kart.lostFor = 0f
        } else if (!kart.isOut) kart.lostFor += dt
    }

    private const val GATE_DEEP = 15f

    /** Puts a lost kart back on the lap, a little before the place where it left. */
    fun takeBack(kart: Kart, track: Track) {
        val lap = track.length
        val done = kart.passed
        var distance = kart.furthest.coerceAtLeast(-30f) - 8f
        // Not in the middle of a ramp.
        fun at() = track.indexAt(((distance % lap) + lap) % lap)
        while (track.shape.y[at()] > 0f) distance -= 4f
        val i = at()
        val travelled = kart.furthest
        KartPhysics.place(kart, track, i * track.step, 0f)
        kart.passed = done
        kart.travelled = minOf(distance, travelled)
        kart.furthest = travelled
        kart.lostFor = 0f
        Chassis.rest(kart, above = 1.2f)
        kart.drift = 0
        kart.swirl = 0f
        kart.recovering = false
        kart.boosting = false
        kart.safe = KartRules.SAFE_SECONDS
        KartPhysics.setSpeed(kart, 12f)
    }
}
