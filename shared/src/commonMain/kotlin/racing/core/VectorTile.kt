package racing.core

/** The bytes of a map tile. In a city they can be more than fits in memory, so a phone may leave them in a file. */
interface TileBytes {
    val size: Int

    /** Throws [IndexOutOfBoundsException] past the end. */
    operator fun get(at: Int): Byte
    fun copy(from: Int, until: Int): ByteArray
}

internal class BytesInMemory(private val bytes: ByteArray) : TileBytes {
    override val size get() = bytes.size
    override fun get(at: Int) = bytes[at]
    override fun copy(from: Int, until: Int) = bytes.copyOfRange(from, until)
}

/**
 * One shape of a map layer, in tile units: 0 to 4096 from west to east and from north to south, and a little beyond.
 * A tile can have a hundred thousand of them, so each only knows its place in the tile and reads the rest when asked.
 */
internal class TileShape(private val layer: TileLayer, private val from: Int, private val until: Int) {
    fun text(name: String) = tag(name) as? String
    fun number(name: String) = (tag(name) as? Number)?.toFloat()
    fun isTrue(name: String) = tag(name) == true

    private fun tag(name: String): Any? = checked {
        val wanted = layer.keys.indexOf(name)
        val feature = Fields(layer.bytes, from, until)
        while (wanted >= 0 && feature.next()) if (feature.field == 2) {
            val pairs = feature.part()
            while (pairs.hasMore) {
                val key = pairs.varint().toInt()
                val value = pairs.varint().toInt()
                if (key == wanted) return layer.value(value)
            }
        }
        null
    }

    /** Lines or outlines, each as x, y, x, y and so on. Reads them again each time. */
    val parts: List<FloatArray> get() = checked {
        val parts = mutableListOf<FloatArray>()
        val feature = Fields(layer.bytes, from, until)
        while (feature.next()) if (feature.field == 4) {
            val drawing = feature.part()
            var points = FloatArray(16)
            var count = 0
            var x = 0L
            var y = 0L
            fun finish() {
                if (count > 0) parts += points.copyOf(count)
                count = 0
            }
            while (drawing.hasMore) {
                val command = drawing.varint().toInt()
                // 1 starts a new line, 2 draws on, 7 closes a shape.
                if (command and 7 == 7) continue
                repeat(command ushr 3) {
                    if (command and 7 == 1) finish()
                    x += zigzag(drawing.varint())
                    y += zigzag(drawing.varint())
                    if (count == points.size) points = points.copyOf(count * 2)
                    points[count++] = x * layer.scale
                    points[count++] = y * layer.scale
                }
            }
            finish()
        }
        parts
    }
}

internal class TileLayer(val bytes: TileBytes, val keys: List<String>, private val values: IntList, val scale: Float) {
    fun value(i: Int): Any {
        val value = Fields(bytes, values[i * 2], values[i * 2 + 1])
        var result: Any = ""
        while (value.next()) result = when (value.field) {
            1 -> value.text()
            2 -> Float.fromBits(value.number.toInt())
            3 -> Double.fromBits(value.number)
            6 -> zigzag(value.number)
            7 -> value.number != 0L
            else -> value.number
        }
        return result
    }
}

/**
 * Reads the layers in [wanted] from a map tile in the Mapbox Vector Tile format, which most OpenStreetMap servers use.
 * The specification: https://github.com/mapbox/vector-tile-spec/tree/master/2.1
 * Throws [IllegalArgumentException] when the bytes aren't such a tile.
 */
internal fun readTile(bytes: TileBytes, wanted: Set<String>): Map<String, List<TileShape>> = checked {
    val layers = mutableMapOf<String, List<TileShape>>()
    val tile = Fields(bytes, 0, bytes.size)
    while (tile.next()) if (tile.field == 3) readLayer(bytes, tile.part(), wanted)?.let { (name, shapes) -> layers[name] = shapes }
    layers
}

private inline fun <T> checked(read: () -> T): T = try {
    read()
} catch (e: IndexOutOfBoundsException) {
    throw IllegalArgumentException("Not a map tile", e)
}

private fun readLayer(bytes: TileBytes, layer: Fields, wanted: Set<String>): Pair<String, List<TileShape>>? {
    var name = ""
    var extent = 4096
    val keys = mutableListOf<String>()
    val values = IntList()
    val features = IntList()
    while (layer.next()) when (layer.field) {
        1 -> name = layer.text().also { if (it !in wanted) return null }
        2 -> features.add(layer.from, layer.until)
        3 -> keys += layer.text()
        4 -> values.add(layer.from, layer.until)
        5 -> extent = layer.number.toInt()
    }
    val about = TileLayer(bytes, keys, values, 4096f / extent)
    return name to List(features.size / 2) { TileShape(about, features[it * 2], features[it * 2 + 1]) }
}

private fun zigzag(n: Long) = (n ushr 1) xor -(n and 1)

/** Steps through the fields of a Protocol Buffers message. */
private class Fields(private val bytes: TileBytes, private var at: Int, private val end: Int) {
    var field = 0; private set

    /** The value of a number field. */
    var number = 0L; private set

    /** Where the last part, text or group of fields is. */
    var from = 0; private set
    var until = 0; private set

    val hasMore get() = at < end

    fun next(): Boolean {
        if (at >= end) return false
        val key = varint().toInt()
        field = key ushr 3
        when (key and 7) {
            0 -> number = varint()
            1 -> number = fixed(8)
            5 -> number = fixed(4)
            2 -> {
                val size = varint()
                require(size in 0..(end - at).toLong()) { "Not a map tile" }
                from = at
                until = at + size.toInt()
                at = until
            }
            else -> throw IllegalArgumentException("Not a map tile")
        }
        return true
    }

    fun part() = Fields(bytes, from, until)
    fun text() = bytes.copy(from, until).decodeToString()

    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val b = bytes[at++].toInt()
            value = value or ((b and 0x7f).toLong() shl shift)
            if (b >= 0) return value
            shift += 7
            require(shift < 64) { "Not a map tile" }
        }
    }

    private fun fixed(size: Int): Long {
        var value = 0L
        for (i in 0 until size) value = value or ((bytes[at++].toLong() and 0xff) shl (i * 8))
        return value
    }
}
