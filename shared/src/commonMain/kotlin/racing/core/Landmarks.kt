package racing.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Gives each kind of place its own look, so everyone knows what it is without reading: a dome and a star for a synagogue,
 * a clock tower for a school, columns for a bank, an awning and giant food for a restaurant, and so on.
 */
internal class Landmarks(private val mesh: BlockBuilder) {
    /**
     * A place to build from: along the wall, up, and out to the street. Everything is [size] times as large.
     * With [forward], round things lie on their side and point to the street, like a wheel on the wall.
     */
    private inner class Spot(
        val x: Float, val y: Float, val z: Float, val outX: Float, val outZ: Float, val size: Float = 1f, val forward: Boolean = false,
    ) {
        fun moved(along: Float, up: Float, out: Float, size: Float = 1f, forward: Boolean = false) =
            Spot(x + (outZ * along + outX * out) * this.size, y + up * this.size, z + (-outX * along + outZ * out) * this.size, outX, outZ, this.size * size, forward)

        fun corner(along: Float, up: Float, out: Float, nAlong: Float, nUp: Float, nOut: Float, colour: FloatArray): Int {
            val u = if (forward) -out else up
            val o = if (forward) up else out
            val nu = if (forward) -nOut else nUp
            val no = if (forward) nUp else nOut
            return mesh.corner(
                x + (outZ * along + outX * o) * size, y + u * size, z + (-outX * along + outZ * o) * size,
                outZ * nAlong + outX * no, nu, -outX * nAlong + outZ * no, colour,
            )
        }

        /** A box that stands on this spot. */
        fun box(wide: Float, high: Float, deep: Float, colour: FloatArray) {
            val w = wide / 2
            val d = deep / 2
            face(w, 0f, -d, w, 0f, d, w, high, d, w, high, -d, 1f, 0f, 0f, colour)
            face(-w, 0f, -d, -w, 0f, d, -w, high, d, -w, high, -d, -1f, 0f, 0f, colour)
            face(-w, 0f, d, w, 0f, d, w, high, d, -w, high, d, 0f, 0f, 1f, colour)
            face(-w, 0f, -d, w, 0f, -d, w, high, -d, -w, high, -d, 0f, 0f, -1f, colour)
            face(-w, high, -d, w, high, -d, w, high, d, -w, high, d, 0f, 1f, 0f, colour)
            face(-w, 0f, -d, w, 0f, -d, w, 0f, d, -w, 0f, d, 0f, -1f, 0f, colour)
        }

        private fun face(
            a1: Float, a2: Float, a3: Float, b1: Float, b2: Float, b3: Float, c1: Float, c2: Float, c3: Float, d1: Float, d2: Float, d3: Float,
            n1: Float, n2: Float, n3: Float, colour: FloatArray,
        ) {
            val first = corner(a1, a2, a3, n1, n2, n3, colour)
            corner(b1, b2, b3, n1, n2, n3, colour)
            corner(c1, c2, c3, n1, n2, n3, colour)
            corner(d1, d2, d3, n1, n2, n3, colour)
            mesh.triangle(first, first + 1, first + 2)
            mesh.triangle(first, first + 2, first + 3)
        }

        /** Something round, like made on a potter's wheel: pairs of how wide and how high, from bottom to top. */
        fun round(colour: FloatArray, vararg shape: Float, sides: Int = 12, part: Float = 1f, from: Float = 0f) {
            for (k in 2 until shape.size step 2) {
                val r1 = shape[k - 2]; val h1 = shape[k - 1]; val r2 = shape[k]; val h2 = shape[k + 1]
                val length = sqrt((r2 - r1) * (r2 - r1) + (h2 - h1) * (h2 - h1))
                if (length < 1e-4f) continue
                val nr = (h2 - h1) / length
                val nh = (r1 - r2) / length
                var before = -1
                for (i in 0..sides) {
                    val angle = (from + part * i / sides) * 2 * PI.toFloat()
                    val c = cos(angle)
                    val s = sin(angle)
                    val a = corner(r1 * c, h1, r1 * s, nr * c, nh, nr * s, colour)
                    corner(r2 * c, h2, r2 * s, nr * c, nh, nr * s, colour)
                    if (before >= 0) {
                        // At the point of a cone, one of them has no size.
                        mesh.triangle(before, a, before + 1)
                        mesh.triangle(a, a + 1, before + 1)
                    }
                    before = a
                }
            }
        }

        fun ball(colour: FloatArray, radius: Float, squash: Float = 1f) {
            val shape = FloatArray(14)
            for (k in 0..6) {
                val angle = (k / 6f - 0.5f) * PI.toFloat()
                shape[k * 2] = radius * cos(angle)
                shape[k * 2 + 1] = radius * squash * (1 + sin(angle))
            }
            round(colour, *shape)
        }

        /** A flat shape on the wall: pairs of along and up. */
        fun flat(colour: FloatArray, vararg shape: Float) {
            val first = corner(shape[0], shape[1], 0f, 0f, 0f, 1f, colour)
            for (k in 2 until shape.size step 2) corner(shape[k], shape[k + 1], 0f, 0f, 0f, 1f, colour)
            for (k in 1 until shape.size / 2 - 1) mesh.triangle(first, first + k, first + k + 1)
        }

        /** A roof with its ridge along the wall's direction out, or the gable of a temple. */
        fun gable(wide: Float, high: Float, deep: Float, front: FloatArray, top: FloatArray) {
            val w = wide / 2
            val d = deep / 2
            moved(0f, 0f, d).flat(front, -w, 0f, w, 0f, 0f, high)
            val slope = sqrt(w * w + high * high)
            face(-w, 0f, -d, -w, 0f, d, 0f, high, d, 0f, high, -d, -high / slope, w / slope, 0f, top)
            face(w, 0f, -d, w, 0f, d, 0f, high, d, 0f, high, -d, high / slope, w / slope, 0f, top)
        }

        fun pyramid(wide: Float, high: Float, colour: FloatArray) = round(colour, wide * 0.71f, 0f, 0f, high, sides = 4, from = 0.125f)
    }

    fun add(front: Front) {
        val wall = Spot(front.x, 0f, front.z, front.outX, front.outZ)
        when (front.kind) {
            PlaceKind.FOOD -> shop(wall, front, food(front.icon))
            PlaceKind.SHOP -> shop(wall, front, if (front.icon == "💈") listOf(BLUE, WHITE) else listOf(PURPLE, WHITE))
            PlaceKind.HEALTH -> health(wall, front)
            PlaceKind.MONEY -> {
                porch(wall, front, WHITE, GREEN)
                coin(wall.moved(0f, front.high + if (front.width > 5f) 1.75f else 0.2f, CitySigns.PORCH_DEEP / 2))
            }
            PlaceKind.CIVIC -> {
                porch(wall, front, WHITE, BLUE)
                if (front.isWhole) flag(wall.moved(0f, maxOf(front.high + 1.9f, 0f), 0.9f), BLUE)
            }
            PlaceKind.SIGHT -> porch(wall, front, CREAM, PINK)
            PlaceKind.SCHOOL -> if (front.icon == "🧸") kindergarten(wall, front) else school(wall, front)
            PlaceKind.WORSHIP -> worship(wall, front)
            PlaceKind.TRAIN -> station(wall, front)
            PlaceKind.PARK -> {}
        }
    }

    /** The roof at the front of a low building, or else a shelf over the sign. */
    private fun above(wall: Spot, front: Front): Spot {
        val roof = front.building.height
        return if (roof < LOW) wall.moved(0f, maxOf(roof, front.high), if (front.high > roof) 0.3f else -2.2f, 1.9f)
        else wall.moved(0f, front.high + 0.25f, 1.5f, 1.15f).also { wall.moved(0f, front.high, 1.3f).box(2.6f, 0.25f, 2.6f, WOOD) }
    }

    private fun roofMiddle(front: Front): Pair<Spot, Float> {
        val s = front.building.outline
        val n = s.size / 2
        val x = (0 until n).sumOf { s[it * 2].toDouble() }.toFloat() / n
        val z = (0 until n).sumOf { s[it * 2 + 1].toDouble() }.toFloat() / n
        // How wide something on the roof can be. L-shaped houses can have their middle outside.
        val room = if (isInside(s, x, z)) (0 until n).minOf { i -> val j = (i + 1) % n; distanceToLine(x, z, s[i * 2], s[i * 2 + 1], s[j * 2], s[j * 2 + 1]) } else 0f
        if (room < 2.5f) return Spot(front.x - front.outX * 3.2f, front.building.height, front.z - front.outZ * 3.2f, front.outX, front.outZ) to 2.6f
        return Spot(x, front.building.height, z, front.outX, front.outZ) to room
    }

    private fun shop(wall: Spot, front: Front, stripes: List<FloatArray>) {
        val w = front.width
        door(wall, -w * 0.3f)
        // Shop window.
        wall.moved(w * 0.12f, 0.5f, 0.08f).flat(WHITE, -w * 0.3f, 0f, w * 0.3f, 0f, w * 0.3f, 1.8f, -w * 0.3f, 1.8f)
        wall.moved(w * 0.12f, 0.65f, 0.12f).flat(GLASS, -w * 0.3f + 0.15f, 0f, w * 0.3f - 0.15f, 0f, w * 0.3f - 0.15f, 1.5f, -w * 0.3f + 0.15f, 1.5f)
        // The awning hangs under the name.
        val many = maxOf(4, (w / 0.9f).toInt())
        val one = w / many
        for (k in 0 until many) {
            val colour = stripes[k % 2]
            val at = wall.moved(-w / 2 + (k + 0.5f) * one, front.low - 0.05f, 0f)
            at.slope(one, 0.15f, 0f, -0.75f, 1.6f, colour)
            at.moved(0f, -1.1f, 1.6f).flat(colour, -one / 2, 0.35f, -one / 2, 0.1f, 0f, 0f, one / 2, 0.1f, one / 2, 0.35f)
        }
        if (hasModel(front.icon)) model(front.icon, above(wall, front))
    }

    private fun Spot.slope(wide: Float, near: Float, nearOut: Float, far: Float, farOut: Float, colour: FloatArray) {
        val length = sqrt((near - far) * (near - far) + (farOut - nearOut) * (farOut - nearOut))
        val nu = (farOut - nearOut) / length
        val no = (near - far) / length
        for (side in floatArrayOf(1f, -1f)) {
            val a = corner(-wide / 2, near, nearOut, 0f, nu * side, no * side, colour)
            corner(wide / 2, near, nearOut, 0f, nu * side, no * side, colour)
            corner(wide / 2, far, farOut, 0f, nu * side, no * side, colour)
            corner(-wide / 2, far, farOut, 0f, nu * side, no * side, colour)
            mesh.triangle(a, a + 1, a + 2)
            mesh.triangle(a, a + 2, a + 3)
        }
    }

    private fun door(wall: Spot, along: Float, colour: FloatArray = WOOD, wide: Float = 1.3f) {
        wall.moved(along, 0f, 0.1f).flat(WHITE, -wide / 2 - 0.15f, 0f, wide / 2 + 0.15f, 0f, wide / 2 + 0.15f, 2.3f, -wide / 2 - 0.15f, 2.3f)
        wall.moved(along, 0f, 0.15f).flat(colour, -wide / 2, 0f, wide / 2, 0f, wide / 2, 2.15f, -wide / 2, 2.15f)
    }

    /** Steps, columns, and a roof like a temple, with the name between them. */
    private fun porch(wall: Spot, front: Front, stone: FloatArray, gable: FloatArray) {
        val w = front.width
        val deep = CitySigns.PORCH_DEEP
        door(wall, 0f, wide = 1.8f)
        wall.moved(0f, 0f, deep / 2).box(w + 0.5f, 0.25f, deep + 0.5f, stone)
        if (front.width <= 5f) return
        val many = if (w > 7f) 4 else 2
        for (k in 0 until many) wall.moved((k / (many - 1f) - 0.5f) * (w - 0.9f), 0.25f, deep - 0.45f)
            .round(stone, 0.48f, 0f, 0.48f, 0.2f, 0.34f, 0.3f, 0.3f, front.low - 0.65f, 0.48f, front.low - 0.5f, 0.48f, front.low - 0.25f, sides = 10)
        wall.moved(0f, front.low, deep / 2).box(w + 0.3f, front.high - front.low + 0.1f, deep, stone)
        wall.moved(0f, front.high + 0.1f, deep / 2).gable(w + 0.9f, 1.7f, deep + 0.5f, gable, stone)
    }

    private fun flag(at: Spot, colour: FloatArray) {
        at.round(STEEL, 0.08f, 0f, 0.08f, 5f, sides = 6)
        at.moved(0f, 5f, 0f).ball(GOLD, 0.18f)
        // White with two stripes.
        at.moved(1.45f, 3.3f, 0f).box(2.7f, 1.6f, 0.06f, WHITE)
        for (up in floatArrayOf(3.5f, 4.45f)) at.moved(1.45f, up, 0f).box(2.72f, 0.25f, 0.1f, colour)
    }

    private fun coin(at: Spot) {
        at.moved(0f, 1.1f, 0f, forward = true).round(GOLD, 0f, -0.2f, 1f, -0.2f, 1.1f, -0.1f, 1.1f, 0.1f, 1f, 0.2f, 0.8f, 0.2f, 0.75f, 0.12f, 0f, 0.12f, sides = 20)
        at.moved(0f, 0.65f, 0.16f).flat(WOOD, -0.12f, 0f, 0.12f, 0f, 0.12f, 0.9f, -0.12f, 0.9f)
    }

    private fun health(wall: Spot, front: Front) {
        if (front.icon != "💊" && !front.isWhole) door(wall, 0f) else shop(wall, front, listOf(MINT, WHITE))
        // A green cross for a pharmacy and a blue one for everything else.
        val colour = if (front.icon == "💊") MINT else BLUE
        val at = above(wall, front)
        at.moved(0f, 0.1f, 0f).box(0.75f, 2.1f, 0.5f, colour)
        at.moved(0f, 0.78f, 0f).box(2.1f, 0.75f, 0.52f, colour)
    }

    private fun clock(at: Spot, radius: Float) {
        at.forward().round(WOOD, radius, -0.15f, radius, 0.1f, 0f, 0.1f, sides = 20)
        at.moved(0f, 0f, 0.04f).forward().round(WHITE, radius * 0.86f, 0f, radius * 0.86f, 0.1f, 0f, 0.1f, sides = 20)
        val hands = at.moved(0f, 0f, 0.2f)
        hands.flat(DARK, -0.06f, -0.1f, 0.06f, -0.1f, 0.06f, radius * 0.7f, -0.06f, radius * 0.7f)
        hands.flat(DARK, -0.1f, -0.06f, radius * 0.5f, -0.06f, radius * 0.5f, 0.06f, -0.1f, 0.06f)
    }

    private fun Spot.forward() = moved(0f, 0f, 0f, forward = true)

    private fun school(wall: Spot, front: Front) {
        door(wall, 0f, RED, 2f)
        if (!front.isWhole) return
        // A tower with a clock and a bell on top, in the middle of the front.
        val top = maxOf(front.building.height, front.high + 0.4f)
        val tower = wall.moved(0f, top, -1.9f)
        tower.moved(0f, -0.4f, 0f).box(3.8f, 4.4f, 3.8f, YELLOW)
        tower.moved(0f, 4f, 0f).box(4.3f, 0.35f, 4.3f, WHITE)
        clock(tower.moved(0f, 2.2f, 1.95f), 1.3f)
        for (a in floatArrayOf(-1.3f, 1.3f)) for (b in floatArrayOf(-1.3f, 1.3f)) tower.moved(a, 4.35f, b).box(0.35f, 1.5f, 0.35f, WHITE)
        tower.moved(0f, 4.7f, 0f).round(GOLD, 0.7f, 0f, 0.55f, 0.2f, 0.45f, 0.7f, 0.15f, 1f, 0f, 1.05f)
        tower.moved(0f, 5.85f, 0f).pyramid(4.5f, 3.6f, RED)
        // Two pencils beside the door.
        for (side in floatArrayOf(-1f, 1f)) {
            val pencil = wall.moved(side * minOf(front.width / 2 - 0.3f, 4.6f), 0f, 1f)
            pencil.round(if (side > 0f) BLUE else RED, 0.38f, 0f, 0.38f, 3.1f, sides = 6)
            pencil.moved(0f, 3.1f, 0f).round(CREAM, 0.38f, 0f, 0.13f, 0.65f, sides = 6)
            pencil.moved(0f, 3.75f, 0f).round(DARK, 0.13f, 0f, 0f, 0.25f, sides = 6)
        }
    }

    /** Huge toy blocks. */
    private fun kindergarten(wall: Spot, front: Front) {
        door(wall, 0f, GREEN)
        val at = above(wall, front)
        at.moved(-0.75f, 0f, 0f).box(1.2f, 1.2f, 1.2f, RED)
        at.moved(0.75f, 0f, 0f).box(1.2f, 1.2f, 1.2f, BLUE)
        at.moved(0f, 1.2f, 0f).box(1.2f, 1.2f, 1.2f, YELLOW)
        at.moved(0f, 2.4f, 0f).ball(GREEN, 0.5f)
    }

    private fun worship(wall: Spot, front: Front) {
        val (middle, room) = roofMiddle(front)
        val church = front.icon == "⛪"
        val mosque = front.icon == "🕌"
        // A tall door with a round top.
        for ((wide, out, colour) in listOf(Triple(1.5f, 0.1f, WHITE), Triple(1.2f, 0.16f, if (mosque) GREEN else BLUE))) {
            val arch = FloatArray(2 * 11)
            arch[0] = -wide; arch[1] = 0f
            for (k in 0..8) {
                val angle = PI.toFloat() * k / 8
                arch[2 + k * 2] = -wide * cos(angle)
                arch[3 + k * 2] = 1.9f + wide * 0.9f * sin(angle)
            }
            arch[20] = wide; arch[21] = 0f
            wall.moved(0f, 0f, out).flat(colour, *arch)
        }
        for (side in floatArrayOf(-1f, 1f)) wall.moved(side * minOf(2.5f, front.width / 2), 0f, 0.7f).round(WHITE, 0.45f, 0f, 0.45f, 0.25f, 0.3f, 0.35f, 0.3f, 2.9f, 0.5f, 3.2f, 0.5f, 3.4f, 0f, 3.4f, sides = 10)
        if (!front.isWhole) return
        if (church) {
            val tower = wall.moved(0f, front.building.height - 0.3f, -2f)
            tower.box(3.4f, 5f, 3.4f, WHITE)
            tower.moved(0f, 5f, 0f).pyramid(3.8f, 5.5f, RED)
            tower.moved(0f, 10.2f, 0f).box(0.22f, 1.8f, 0.22f, GOLD)
            tower.moved(0f, 11.1f, 0f).box(1.1f, 0.22f, 0.22f, GOLD)
            return
        }
        // A big dome on a round wall.
        val r = (room * 0.72f).coerceIn(2.2f, 7.5f)
        val colour = if (mosque) GREEN else BLUE
        middle.round(WHITE, r * 1.08f, -0.3f, r * 1.08f, r * 0.35f, r * 1.16f, r * 0.38f, r * 1.16f, r * 0.46f, r, r * 0.46f, sides = 20)
        val dome = FloatArray(16)
        for (k in 0..7) {
            val angle = k / 7f * PI.toFloat() / 2
            dome[k * 2] = r * cos(angle)
            dome[k * 2 + 1] = r * 0.46f + r * 0.95f * sin(angle)
        }
        middle.round(colour, *dome, sides = 20)
        val tip = middle.moved(0f, r * 1.4f, 0f)
        tip.round(GOLD, 0.16f, -0.2f, 0.12f, 1.2f, sides = 6)
        if (mosque) {
            tip.moved(0f, 1.1f, 0f).ball(GOLD, 0.4f)
            val minaret = wall.moved(-front.width / 2, 0f, -1.5f)
            val top = front.building.height + 9f
            minaret.round(WHITE, 1f, 0f, 0.8f, top, 1.4f, top + 0.3f, 1.4f, top + 0.8f, 0.7f, top + 0.8f, 0.7f, top + 2.2f)
            minaret.moved(0f, top + 2.2f, 0f).round(GREEN, 0.95f, 0f, 0.8f, 0.7f, 0f, 2.4f)
        } else if (front.icon == "🕍") {
            star(tip.moved(0f, 2.3f, 0f), 1.4f, GOLD)
            // Another star over the name, where drivers look.
            star(wall.moved(0f, maxOf(front.high + 1.5f, front.building.height - 0.2f), 0.3f), 1.25f, BLUE)
        }
    }

    /** A Star of David: two triangles, seen from both sides. */
    private fun star(at: Spot, radius: Float, colour: FloatArray) {
        for (turn in floatArrayOf(0f, 0.5f)) for (k in 0 until 3) {
            // Each side of a triangle is a thin bar.
            val a = (k / 3f + turn / 3f) * 2 * PI.toFloat()
            val b = a + 2 * PI.toFloat() / 3
            val x1 = radius * sin(a); val y1 = radius * cos(a)
            val x2 = radius * sin(b); val y2 = radius * cos(b)
            val mx = (x1 + x2) / 2; val my = (y1 + y2) / 2
            val size = sqrt(mx * mx + my * my)
            val ix = -mx / size * 0.3f; val iy = -my / size * 0.3f
            for (side in floatArrayOf(1f, -1f)) {
                val o = side * (0.08f + turn * 0.06f)
                val first = at.corner(x1, y1, o, 0f, 0f, side, colour)
                at.corner(x2, y2, o, 0f, 0f, side, colour)
                at.corner(x2 + ix - (x2 - x1) * 0.1f, y2 + iy - (y2 - y1) * 0.1f, o, 0f, 0f, side, colour)
                at.corner(x1 + ix + (x2 - x1) * 0.1f, y1 + iy + (y2 - y1) * 0.1f, o, 0f, 0f, side, colour)
                mesh.triangle(first, first + 1, first + 2)
                mesh.triangle(first, first + 2, first + 3)
            }
        }
    }

    /** A glass roof like a barrel, and a clock. */
    private fun station(wall: Spot, front: Front) {
        door(wall, -1f, BLUE, 1.6f)
        door(wall, 1f, BLUE, 1.6f)
        if (!front.isWhole) return
        val (middle, room) = roofMiddle(front)
        val r = room.coerceIn(2.6f, 9f)
        val long = r * 1.5f
        // Lies on the roof, and points to the street.
        val half = floatArrayOf(r, -long, r, long)
        val barrel = middle.moved(0f, 0f, 0f, forward = true)
        barrel.round(SKY, *half, sides = 10, part = 0.5f, from = 0.5f)
        for (end in floatArrayOf(-long, 0f, long)) barrel.round(WHITE, r, end - 0.25f, r * 1.06f, end - 0.25f, r * 1.06f, end + 0.25f, r, end + 0.25f, sides = 10, part = 0.5f, from = 0.5f)
        barrel.round(SKY, 0f, long, r, long, sides = 10, part = 0.5f, from = 0.5f)
        barrel.round(SKY, r, long + 0.02f, 0f, long + 0.02f, sides = 10, part = 0.5f, from = 0.5f)
        clock(middle.moved(0f, r * 0.45f, long + 0.25f), r * 0.3f)
        // The front of a train that looks out beside the door.
        val train = wall.moved(front.width / 2 - 1.6f, 0f, 1f)
        train.box(2.3f, 2.5f, 2f, RED)
        train.moved(0f, 2.5f, 0f).box(2.5f, 0.2f, 2.2f, WHITE)
        train.moved(0f, 1.35f, 1.05f).flat(GLASS, -0.9f, 0f, 0.9f, 0f, 0.8f, 0.85f, -0.8f, 0.85f)
        for (side in floatArrayOf(-0.7f, 0.7f)) train.moved(side, 0.75f, 1f, forward = true).round(YELLOW, 0.26f, 0f, 0.26f, 0.15f, 0f, 0.15f, sides = 8)
    }

    private fun food(icon: String) = when (icon) {
        "☕" -> listOf(WOOD, CREAM)
        "🍦", "🍩" -> listOf(PINK, WHITE)
        "🍕" -> listOf(RED, WHITE)
        "🍺" -> listOf(GREEN, YELLOW)
        "🍣" -> listOf(DARK, WHITE)
        else -> listOf(ORANGE, WHITE)
    }

    /** A giant model of what you get here, about 2 metres high. */
    private fun model(icon: String, at: Spot) {
        when (icon) {
            "🍕" -> {
                // A slice that stands on its tip.
                val slice = at.moved(0f, 0f, 0f)
                for (side in floatArrayOf(1f, -1f)) {
                    val face = Spot(slice.x + slice.outX * 0.15f * side * slice.size, slice.y, slice.z + slice.outZ * 0.15f * side * slice.size, slice.outX * side, slice.outZ * side, slice.size)
                    face.flat(CHEESE, 0f, 0f, 1f, 1.9f, 0.5f, 2.05f, -0.5f, 2.05f, -1f, 1.9f)
                    for ((x, y) in listOf(-0.35f to 1.5f, 0.4f to 1.6f, 0.02f to 0.95f)) face.moved(x, y, 0f, forward = true).round(RED, 0.24f, 0f, 0.24f, 0.08f, 0f, 0.1f, sides = 10)
                    for ((x, y) in listOf(0.05f to 1.5f, -0.15f to 1.2f, 0.25f to 1.2f)) face.moved(x, y, 0.05f).flat(GREEN, -0.08f, 0f, 0.08f, 0.02f, 0.03f, 0.16f)
                }
                for (k in -4..4) at.moved(k * 0.25f, 1.8f - abs(k) * 0.03f, 0f).ball(CRUST, 0.24f)
            }
            "🍔" -> {
                at.round(BUN, 0f, 0f, 1f, 0f, 1.1f, 0.2f, 1.1f, 0.45f)
                at.round(WOOD, 1.1f, 0.45f, 1.2f, 0.5f, 1.2f, 0.75f, 1.1f, 0.8f)
                at.round(CHEESE, 1.1f, 0.8f, 1.22f, 0.83f, 1.1f, 0.9f)
                at.round(GREEN, 1.1f, 0.9f, 1.28f, 0.97f, 1.1f, 1.05f)
                at.round(BUN, 1.15f, 1.05f, 1.12f, 1.3f, 0.9f, 1.65f, 0.5f, 1.85f, 0f, 1.9f)
            }
            "☕" -> {
                at.round(WHITE, 0f, 0f, 1.25f, 0.05f, 1.35f, 0.15f, 0.6f, 0.2f)
                at.round(WHITE, 0.55f, 0.2f, 0.8f, 0.5f, 0.95f, 1f, 1f, 1.5f, 0.88f, 1.5f, 0.85f, 1.35f)
                at.round(WOOD, 0.86f, 1.36f, 0f, 1.36f)
                at.moved(1.15f, 0.9f, 0f, forward = true).round(WHITE, 0.25f, -0.1f, 0.42f, -0.1f, 0.42f, 0.1f, 0.25f, 0.1f, 0.25f, -0.1f)
            }
            "🍺" -> {
                at.round(GOLD, 0.8f, 0f, 0.85f, 1.5f)
                at.moved(1.05f, 0.75f, 0f, forward = true).round(WHITE, 0.3f, -0.12f, 0.5f, -0.12f, 0.5f, 0.12f, 0.3f, 0.12f, 0.3f, -0.12f)
                for ((x, z) in listOf(0f to 0f, 0.5f to 0.3f, -0.5f to 0.3f, 0f to -0.5f, 0.1f to 0.6f)) at.moved(x, 1.35f, z).ball(WHITE, 0.4f)
            }
            "🍦" -> {
                at.round(CRUST, 0.05f, 0f, 0.65f, 1.3f, 0.7f, 1.35f)
                at.moved(0f, 1.1f, 0f).ball(PINK, 0.72f)
                at.moved(0f, 1.95f, 0f).ball(CREAM, 0.52f)
                at.moved(0f, 2.85f, 0f).ball(RED, 0.18f)
            }
            "🍩" -> {
                val ring = at.moved(0f, 1.15f, 0f, forward = true)
                ring.round(CRUST, 0.45f, 0f, 0.55f, -0.3f, 0.8f, -0.42f, 1.05f, -0.3f, 1.15f, 0f, sides = 18)
                ring.round(PINK, 1.17f, -0.03f, 1.07f, 0.3f, 0.8f, 0.43f, 0.55f, 0.3f, 0.43f, 0f, sides = 18)
                for (k in 0 until 9) ring.moved(0.8f * cos(k * 0.7f), 0.8f * sin(k * 0.7f), 0.43f).box(0.2f, 0.07f, 0.07f, listOf(YELLOW, BLUE, WHITE)[k % 3])
            }
            "🍣" -> for (side in floatArrayOf(-0.75f, 0.75f)) {
                at.moved(side, 0f, 0f).round(DARK, 0.7f, 0f, 0.7f, 1f, sides = 14)
                at.moved(side, 0.1f, 0f).round(WHITE, 0.7f, 0.9f, 0.62f, 0.98f, 0.3f, 0.98f, sides = 14)
                at.moved(side, 0.1f, 0f).round(if (side > 0f) ORANGE else GREEN, 0.3f, 0.98f, 0.25f, 1.1f, 0f, 1.1f)
            }
            "🥐" -> {
                at.ball(BUN, 1f, 0.55f)
                for (side in floatArrayOf(-0.9f, 0.9f)) at.moved(side, 0f, 0f).ball(CRUST, 0.75f, 0.55f)
                for (k in -1..1) at.moved(k * 0.55f, 0.95f - abs(k) * 0.1f, 0f).box(0.12f, 0.12f, 0.9f, CREAM)
            }
            "🧆", "🥙" -> {
                // Half a pita, full of falafel.
                val pita = at.moved(0f, 1.2f, 0f, forward = true)
                pita.round(CRUST, 0f, -0.5f, 0.8f, -0.45f, 1.15f, -0.2f, 1.2f, 0f, 1.15f, 0.2f, 0.8f, 0.45f, 0f, 0.5f, sides = 12, part = 0.5f)
                for (k in -2..2) at.moved(k * 0.42f, 1f, if (k % 2 == 0) 0.05f else -0.05f).ball(if (k % 2 == 0) WOOD else GREEN, 0.34f)
                for (k in -1..1) at.moved(k * 0.5f, 1.3f, 0.1f).ball(RED, 0.22f)
            }
            "🍽" -> {
                // A silver lid on a plate.
                at.round(WHITE, 0f, 0f, 1.1f, 0f, 1.5f, 0.15f, 1.1f, 0.2f)
                at.round(SILVER, 1.15f, 0.2f, 1.15f, 0.35f, 1.02f, 0.8f, 0.7f, 1.2f, 0.3f, 1.38f, 0f, 1.42f, sides = 16)
                at.moved(0f, 1.38f, 0f).ball(GOLD, 0.2f)
            }
            "🥤" -> {
                at.round(ORANGE, 0.55f, 0f, 0.8f, 1.6f)
                at.round(WHITE, 0.9f, 1.6f, 0.9f, 1.75f, 0.5f, 1.95f, 0f, 1.95f)
                at.moved(0.2f, 1.9f, 0f).round(RED, 0.09f, 0f, 0.09f, 0.9f, sides = 6)
            }
            "🛒" -> {
                // A red apple.
                at.round(RED, 0f, 0.1f, 0.4f, 0f, 0.85f, 0.3f, 1.05f, 0.9f, 0.9f, 1.45f, 0.5f, 1.65f, 0f, 1.5f)
                at.moved(0f, 1.5f, 0f).round(WOOD, 0.07f, 0f, 0.1f, 0.5f, sides = 6)
                at.moved(0.35f, 1.8f, 0f).ball(GREEN, 0.3f, 0.4f)
            }
            "💈" -> {
                at.round(SILVER, 0.6f, 0f, 0.6f, 0.25f, 0f, 0.25f)
                for (k in 0 until 6) at.moved(0f, 0.25f + k * 0.28f, 0f).round(listOf(RED, WHITE, BLUE)[k % 3], 0.42f, 0f, 0.42f, 0.28f)
                at.moved(0f, 1.93f, 0f).round(SILVER, 0.6f, 0f, 0.6f, 0.2f, 0.3f, 0.4f, 0f, 0.45f)
            }
            "💐" -> {
                at.round(ORANGE, 0.5f, 0f, 0.7f, 0.8f, 0f, 0.8f)
                for (k in 0 until 3) {
                    val flower = at.moved((k - 1) * 0.65f, 1.3f + (k % 2) * 0.5f, 0.1f)
                    flower.moved(0f, -0.9f, 0f).round(GREEN, 0.06f, 0f, 0.06f, 0.9f, sides = 5)
                    for (leaf in 0 until 5) flower.moved(0.3f * cos(leaf * 1.257f), 0.3f * sin(leaf * 1.257f) - 0.2f, 0f).ball(listOf(PINK, WHITE, PURPLE)[k], 0.22f)
                    flower.moved(0f, -0.18f, 0.15f).ball(YELLOW, 0.2f)
                }
            }
            "👕", "🛍", "👟", "📱", "📖" -> {
                // A shopping bag with a smile.
                at.box(1.5f, 1.7f, 0.9f, PINK)
                for (side in floatArrayOf(0.46f, -0.46f)) at.moved(0f, 1.7f, side * 0.6f, forward = true).round(WHITE, 0.3f, -0.05f, 0.42f, -0.05f, 0.42f, 0.05f, 0.3f, 0.05f, 0.3f, -0.05f, part = 0.5f, from = 0.5f)
                for (side in floatArrayOf(-0.3f, 0.3f)) at.moved(side, 1.05f, 0.47f).flat(DARK, -0.1f, 0f, 0.1f, 0f, 0.1f, 0.22f, -0.1f, 0.22f)
                at.moved(0f, 0.55f, 0.47f).flat(DARK, -0.4f, 0.2f, -0.2f, 0f, 0.2f, 0f, 0.4f, 0.2f, 0.2f, 0.1f, -0.2f, 0.1f)
            }
            "⛽" -> {
                at.box(1.2f, 2f, 0.9f, RED)
                at.moved(0f, 1.1f, 0.47f).flat(WHITE, -0.4f, 0f, 0.4f, 0f, 0.4f, 0.6f, -0.4f, 0.6f)
                at.moved(0.75f, 0.6f, 0f).box(0.15f, 1f, 0.15f, DARK)
            }
        }
    }

    companion object {
        /** Buildings up to this height have things on their roof. Higher, nobody would see them. */
        private const val LOW = 9f
        private val MODELS = setOf("🍕", "🍔", "☕", "🍺", "🍦", "🍩", "🍣", "🥐", "🧆", "🥙", "🍽", "🥤", "🛒", "💈", "💐", "👕", "🛍", "👟", "📱", "📖", "⛽")

        /** True when [icon] is shown as a real thing, so it needs no picture. */
        fun hasModel(icon: String) = icon in MODELS || icon in setOf("💊", "🏦", "🧸")

        private val WHITE = Colours.hex("faf7ee")
        private val CREAM = Colours.hex("fff0cc")
        private val DARK = Colours.hex("2b2838")
        private val RED = Colours.hex("ef3e36")
        private val ORANGE = Colours.hex("ff8a2b")
        private val YELLOW = Colours.hex("ffc928")
        private val GOLD = Colours.hex("ffb81f")
        private val GREEN = Colours.hex("45b649")
        private val MINT = Colours.hex("19b57a")
        private val BLUE = Colours.hex("2f74e6")
        private val SKY = Colours.hex("7fd0f5")
        private val GLASS = Colours.hex("2f6f9f")
        private val PURPLE = Colours.hex("8a5cf0")
        private val PINK = Colours.hex("ff7fb0")
        private val WOOD = Colours.hex("7a4526")
        private val CRUST = Colours.hex("e0a050")
        private val BUN = Colours.hex("d98a3a")
        private val CHEESE = Colours.hex("ffd45a")
        private val STEEL = Colours.hex("9aa0ac")
        private val SILVER = Colours.hex("d5dbe4")
    }
}
