package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A round trip over real streets, smooth enough to race on. Positions are in game metres, a few metres apart. */
internal class StreetRoute(val points: FloatArray, val names: List<String?>, val score: Float = 0f)

/**
 * Looks for round trips over the streets around 0, 0. It draws circles through the start, follows the streets along
 * each circle, and keeps the trips that are long enough, never touch themselves and can be driven fast.
 */
internal class StreetRouteFinder(map: StreetMap, private val scale: Float, private val halfWidth: Float) {
    private val x: FloatArray
    private val z: FloatArray
    private val links: Array<MutableList<Link>>
    private val useful: BooleanArray

    private class Link(val to: Int, val length: Float, val name: String?)

    init {
        val count = (map.streets.maxOfOrNull { maxOf(it.from, it.to) } ?: -1) + 1
        x = FloatArray(count)
        z = FloatArray(count)
        links = Array(count) { mutableListOf() }
        for (street in map.streets) {
            if (street.isFast) continue
            x[street.from] = street.x1; z[street.from] = street.z1
            x[street.to] = street.x2; z[street.to] = street.z2
            val length = distance(street.from, street.to)
            links[street.from] += Link(street.to, length, street.name)
            links[street.to] += Link(street.from, length, street.name)
        }
        // Dead ends can't be part of a round trip.
        useful = BooleanArray(x.size) { true }
        val open = IntArray(x.size) { links[it].size }
        val ends = ArrayDeque(open.indices.filter { open[it] < 2 })
        while (ends.isNotEmpty()) {
            val end = ends.removeFirst()
            if (!useful[end]) continue
            useful[end] = false
            for (link in links[end]) if (useful[link.to] && --open[link.to] < 2) ends += link.to
        }
    }

    /** The best trips, best first. The same map and [seed] always give the same trips. Empty when there are none. */
    fun find(seed: Int, tries: Int = 220): List<StreetRoute> {
        val start = nearest(0f, 0f) ?: return emptyList()
        val random = GameRandom(seed)
        val found = mutableListOf<Pair<Float, StreetRoute>>()
        val seen = HashSet<Int>()
        repeat(tries) {
            val lap = SHORTEST + random.next() * (LONGEST - SHORTEST)
            // Streets are never a perfect circle, so the circle is smaller than the lap.
            val radius = lap / scale / (2 * PI_F) * (0.65f + random.next() * 0.35f)
            val towards = random.next() * TWO_PI
            val middleX = x[start] + sin(towards) * radius
            val middleZ = z[start] + cos(towards) * radius
            val stops = 3 + random.nextInt(3)
            val through = mutableListOf(start)
            for (k in 1 until stops) {
                val angle = towards + PI_F + k * TWO_PI / stops + (random.next() - 0.5f) * 0.6f
                val reach = radius * (0.75f + random.next() * 0.6f)
                through += nearest(middleX + sin(angle) * reach, middleZ + cos(angle) * reach) ?: return@repeat
            }
            val trip = roundTrip(through) ?: return@repeat
            if (!seen.add(trip.fold(0) { sum, node -> sum + node * 7919 })) return@repeat
            val length = trip.indices.sumOf { distance(trip[it], trip[(it + 1) % trip.size]).toDouble() }.toFloat() * scale
            if (length !in SHORTEST * 0.9f..LONGEST * 1.15f) return@repeat
            val route = smooth(trip) ?: return@repeat
            val score = score(route, length)
            found += score to StreetRoute(route.points, route.names, score)
        }
        return found.sortedBy { it.first }.map { it.second }
    }

    private fun distance(a: Int, b: Int): Float {
        val dx = x[a] - x[b]
        val dz = z[a] - z[b]
        return sqrt(dx * dx + dz * dz)
    }

    private fun nearest(px: Float, pz: Float): Int? = x.indices.filter { useful[it] }.minByOrNull {
        val dx = x[it] - px
        val dz = z[it] - pz
        dx * dx + dz * dz
    }

    /** The streets from stop to stop and back to the first, with every side trip cut off. */
    private fun roundTrip(stops: List<Int>): List<Int>? {
        val used = BooleanArray(x.size)
        val whole = mutableListOf<Int>()
        for (i in stops.indices) {
            val to = stops[(i + 1) % stops.size]
            if (stops[i] == to) continue
            val leg = way(stops[i], to, used) ?: return null
            for (node in leg) used[node] = true
            whole += leg.dropLast(1)
        }
        // When the trip comes back to a place it passed before, keep only the longer of the two parts.
        var trip: List<Int> = whole
        while (true) {
            val at = HashMap<Int, Int>()
            var cut: Pair<Int, Int>? = null
            for ((i, node) in trip.withIndex()) {
                val before = at.put(node, i) ?: continue
                cut = before to i
                break
            }
            val (from, to) = cut ?: break
            trip = if (to - from > trip.size / 2) trip.subList(from, to) else trip.subList(0, from) + trip.subList(to, trip.size)
        }
        return trip.takeIf { it.size >= 4 }
    }

    /** The shortest way, staying off streets in [used] where it can. */
    private fun way(from: Int, to: Int, used: BooleanArray): List<Int>? {
        val cost = FloatArray(x.size) { Float.MAX_VALUE }
        val before = IntArray(x.size) { -1 }
        val queue = Queue()
        cost[from] = 0f
        queue.add(0f, from)
        while (true) {
            val (reached, node) = queue.take() ?: return null
            if (node == to) break
            if (reached > cost[node]) continue
            for (link in links[node]) {
                if (!useful[link.to]) continue
                val next = reached + link.length * if (used[link.to] && link.to != to) 12f else 1f
                if (next >= cost[link.to]) continue
                cost[link.to] = next
                before[link.to] = node
                queue.add(next, link.to)
            }
        }
        val way = mutableListOf(to)
        while (way.last() != from) way += before[way.last()]
        return way.asReversed()
    }

    /** Rounds the corners. Null when the trip comes too close to itself, or has a turn that is too tight. */
    private fun smooth(trip: List<Int>): StreetRoute? {
        val n0 = trip.size
        val lengths = FloatArray(n0) { distance(trip[it], trip[(it + 1) % n0]) * scale }
        val total = lengths.sum()
        val count = (total / SPACING).roundToInt()
        val step = total / count
        val p = FloatArray(count * 2)
        val names = arrayOfNulls<String>(count)
        var part = 0
        var done = 0f
        for (i in 0 until count) {
            val goal = i * step
            while (part < n0 - 1 && done + lengths[part] < goal) done += lengths[part++]
            val a = trip[part]
            val b = trip[(part + 1) % n0]
            val t = ((goal - done) / lengths[part]).coerceIn(0f, 1f)
            p[i * 2] = (x[a] + (x[b] - x[a]) * t) * scale
            p[i * 2 + 1] = (z[a] + (z[b] - z[a]) * t) * scale
            names[i] = links[a].first { it.to == b }.name
        }
        var round = blur(p, ROUNDING / step)
        for (k in 0..40) {
            val tight = BooleanArray(count) { abs(bend(round, it)) > SHARPEST }
            if (tight.none { it }) break
            if (k == 40) return null
            val softer = round.copyOf()
            for (i in 0 until count) {
                if ((-6..6).none { tight[(i + it + count) % count] }) continue
                for (axis in 0..1) softer[i * 2 + axis] = (-3..3).sumOf { round[(i + it + count) % count * 2 + axis].toDouble() }.toFloat() / 7
            }
            round = softer
        }
        if (touchesItself(round, step)) return null
        return StreetRoute(round, names.asList())
    }

    private fun blur(p: FloatArray, width: Float): FloatArray {
        val n = p.size / 2
        val reach = (width * 3).roundToInt()
        val weights = FloatArray(reach * 2 + 1) { val d = (it - reach) / width; exp(-d * d / 2) }
        val sum = weights.sum()
        return FloatArray(p.size) { k ->
            var value = 0f
            for (w in weights.indices) value += weights[w] * p[((k / 2 + w - reach) % n + n) % n * 2 + k % 2]
            value / sum
        }
    }

    /** How sharply the line turns at a point, in radians for each metre. */
    private fun bend(p: FloatArray, i: Int): Float {
        val n = p.size / 2
        val a = (i + n - 1) % n * 2
        val b = i * 2
        val c = (i + 1) % n * 2
        val ux = p[b] - p[a]; val uz = p[b + 1] - p[a + 1]
        val vx = p[c] - p[b]; val vz = p[c + 1] - p[b + 1]
        val u = sqrt(ux * ux + uz * uz)
        val v = sqrt(vx * vx + vz * vz)
        if (u < 0.01f || v < 0.01f) return 1f
        val turn = wrapAngle(kotlin.math.atan2(vx, vz) - kotlin.math.atan2(ux, uz))
        return turn / ((u + v) / 2)
    }

    private fun touchesItself(p: FloatArray, step: Float): Boolean {
        val n = p.size / 2
        val needed = halfWidth * 2 + APART
        val grid = Nearby(needed)
        for (i in 0 until n) grid.add(i, p[i * 2], p[i * 2 + 1])
        for (i in 0 until n) {
            var touches = false
            grid.each(p[i * 2], p[i * 2 + 1], needed) { j ->
                val along = minOf(abs(i - j), n - abs(i - j)) * step
                val dx = p[i * 2] - p[j * 2]
                val dz = p[i * 2 + 1] - p[j * 2 + 1]
                if (along > 76f && dx * dx + dz * dz < needed * needed) touches = true
            }
            if (touches) return true
        }
        return false
    }

    /** Lower is better: close to the player, about the right length, and with a fair number of turns. */
    private fun score(route: StreetRoute, length: Float): Float {
        val p = route.points
        val n = p.size / 2
        val away = (0 until n).minOf { sqrt(p[it * 2] * p[it * 2] + p[it * 2 + 1] * p[it * 2 + 1]) }
        val turning = (0 until n).sumOf { abs(bend(p, it)).toDouble() }.toFloat() * SPACING / (PI_F / 2)
        val middle = (SHORTEST + LONGEST) / 2
        return away / 120f + abs(length - middle) / middle * 1.5f - minOf(turning, 12f) * 0.1f
    }

    /** A heap: the nearest place comes out first. */
    private class Queue {
        private val costs = mutableListOf<Float>()
        private val nodes = mutableListOf<Int>()

        fun add(cost: Float, node: Int) {
            costs += cost
            nodes += node
            var i = costs.size - 1
            while (i > 0 && costs[(i - 1) / 2] > costs[i]) {
                swap(i, (i - 1) / 2)
                i = (i - 1) / 2
            }
        }

        fun take(): Pair<Float, Int>? {
            if (costs.isEmpty()) return null
            val first = costs[0] to nodes[0]
            swap(0, costs.size - 1)
            costs.removeAt(costs.size - 1)
            nodes.removeAt(nodes.size - 1)
            var i = 0
            while (true) {
                var least = i
                for (child in i * 2 + 1..i * 2 + 2) if (child < costs.size && costs[child] < costs[least]) least = child
                if (least == i) return first
                swap(i, least)
                i = least
            }
        }

        private fun swap(a: Int, b: Int) {
            val cost = costs[a]; costs[a] = costs[b]; costs[b] = cost
            val node = nodes[a]; nodes[a] = nodes[b]; nodes[b] = node
        }
    }

    companion object {
        /** A lap in game metres. */
        const val SHORTEST = 1500f
        const val LONGEST = 2700f
        const val SPACING = 4f

        /** How far a street corner is spread out. */
        private const val ROUNDING = 12.5f

        /** Karts turn about 1 / 19 at full speed without drifting. */
        private const val SHARPEST = 0.056f

        /** Free ground between two parts of the road that pass each other. */
        private const val APART = 20f
    }
}
