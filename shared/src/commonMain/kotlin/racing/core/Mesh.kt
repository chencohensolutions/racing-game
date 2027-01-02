package racing.core

import kotlin.math.sqrt

/** Triangles with a colour for each corner, ready for any phone's 3D library. */
interface Mesh {
    /** x, y, z for each corner. */
    val positions: FloatArray

    /** Normal as x, y, z for each corner. */
    val normals: FloatArray

    /** Linear red, green, blue, alpha for each corner. */
    val colours: FloatArray
    val indices: IntArray
}

internal class MeshBuilder {
    private val p = FloatList()
    private val n = FloatList()
    private val c = FloatList()
    private val ix = IntList()

    /** Four corners for the next [quad], in the order near left, near right, far left, far right, seen from above. */
    val corners = FloatArray(12)

    fun build(): Mesh = object : Mesh {
        override val positions = p.toArray()
        override val normals = n.toArray()
        override val colours = c.toArray()
        override val indices = ix.toArray()
    }

    /** With [below], the other side is the visible one. */
    fun quad(colour: FloatArray, below: Boolean = false) {
        val q = corners
        val ux = q[6] - q[3]; val uy = q[7] - q[4]; val uz = q[8] - q[5]
        val vx = q[0] - q[9]; val vy = q[1] - q[10]; val vz = q[2] - q[11]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val size = sqrt(nx * nx + ny * ny + nz * nz) * if (below) -1f else 1f
        nx /= size; ny /= size; nz /= size
        val first = p.size / 3
        for (value in q) p.add(value)
        repeat(4) {
            n.add(nx, ny, nz)
            c.add(colour[0], colour[1], colour[2], 1f)
        }
        // Counter-clockwise from above, so the top side is the visible one.
        if (below) {
            ix.add(first, first + 2, first + 1)
            ix.add(first + 1, first + 2, first + 3)
        } else {
            ix.add(first, first + 1, first + 2)
            ix.add(first + 1, first + 3, first + 2)
        }
    }

    /** A level shape with any outline. */
    fun flat(shape: FloatArray, y: Float, colour: FloatArray) {
        val t = triangles(shape)
        val first = p.size / 3
        for (i in 0 until shape.size / 2) {
            p.add(shape[i * 2], y, shape[i * 2 + 1])
            n.add(0f, 1f, 0f)
            c.add(colour[0], colour[1], colour[2], 1f)
        }
        for (k in t.indices step 3) {
            val a = t[k]; val b = t[k + 1]; val e = t[k + 2]
            val turn = (shape[b * 2 + 1] - shape[a * 2 + 1]) * (shape[e * 2] - shape[a * 2]) - (shape[b * 2] - shape[a * 2]) * (shape[e * 2 + 1] - shape[a * 2 + 1])
            if (turn > 0f) ix.add(first + a, first + b, first + e) else ix.add(first + a, first + e, first + b)
        }
    }
}

/** Numbers that grow in number, without an object for each: a city has hundreds of thousands. */
internal class FloatList {
    private var data = FloatArray(4096)
    var size = 0; private set

    operator fun get(i: Int) = data[i]

    fun add(value: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun add(a: Float, b: Float, c: Float) {
        add(a); add(b); add(c)
    }

    fun add(a: Float, b: Float, c: Float, d: Float) {
        add(a, b, c); add(d)
    }

    fun toArray() = data.copyOf(size)
}

internal class IntList {
    private var data = IntArray(4096)
    var size = 0; private set

    operator fun get(i: Int): Int {
        if (i !in 0 until size) throw IndexOutOfBoundsException()
        return data[i]
    }

    fun add(a: Int, b: Int) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = a; data[size++] = b
    }

    /** A triangle. */
    fun add(a: Int, b: Int, c: Int) {
        if (size + 3 > data.size) data = data.copyOf(data.size * 2)
        data[size] = a; data[size + 1] = b; data[size + 2] = c
        size += 3
    }

    fun toArray() = data.copyOf(size)
}
