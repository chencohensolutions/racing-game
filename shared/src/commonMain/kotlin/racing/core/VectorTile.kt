package racing.core

/** One shape of a map layer, in tile units: 0 to 4096 from west to east and from north to south, and a little beyond. */
internal class TileShape(val parts: List<FloatArray>, val tags: Map<String, Any>) {
    fun text(name: String) = tags[name] as? String
    fun number(name: String) = (tags[name] as? Number)?.toFloat()
}

/**
 * Reads the layers in [wanted] from a map tile in the Mapbox Vector Tile format, which most OpenStreetMap servers use.
 * The specification: https://github.com/mapbox/vector-tile-spec/tree/master/2.1
 * Throws [IllegalArgumentException] when the bytes aren't such a tile.
 */
internal fun readTile(bytes: ByteArray, wanted: Set<String>): Map<String, List<TileShape>> {
    val layers = mutableMapOf<String, List<TileShape>>()
    try {
        val tile = Fields(bytes, 0, bytes.size)
        while (tile.next()) if (tile.field == 3) readLayer(tile.part(), wanted)?.let { (name, shapes) -> layers[name] = shapes }
    } catch (e: IndexOutOfBoundsException) {
        throw IllegalArgumentException("Not a map tile", e)
    }
    return layers
}

private fun readLayer(layer: Fields, wanted: Set<String>): Pair<String, List<TileShape>>? {
    var name = ""
    var extent = 4096
    val keys = mutableListOf<String>()
    val values = mutableListOf<Any>()
    val features = mutableListOf<Fields>()
    while (layer.next()) when (layer.field) {
        1 -> name = layer.text().also { if (it !in wanted) return null }
        2 -> features += layer.part()
        3 -> keys += layer.text()
        4 -> values += readValue(layer.part())
        5 -> extent = layer.number.toInt()
    }
    return name to features.map { readFeature(it, keys, values, 4096f / extent) }
}

private fun readValue(value: Fields): Any {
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

private fun readFeature(feature: Fields, keys: List<String>, values: List<Any>, scale: Float): TileShape {
    val tags = mutableMapOf<String, Any>()
    val parts = mutableListOf<FloatArray>()
    while (feature.next()) when (feature.field) {
        2 -> {
            val pairs = feature.part()
            while (pairs.hasMore) tags[keys[pairs.varint().toInt()]] = values[pairs.varint().toInt()]
        }
        4 -> {
            val drawing = feature.part()
            val points = mutableListOf<Float>()
            var x = 0L
            var y = 0L
            fun finish() {
                if (points.isNotEmpty()) parts += points.toFloatArray()
                points.clear()
            }
            while (drawing.hasMore) {
                val command = drawing.varint().toInt()
                // 1 starts a new line, 2 draws on, 7 closes a shape.
                if (command and 7 == 7) continue
                repeat(command ushr 3) {
                    if (command and 7 == 1) finish()
                    x += zigzag(drawing.varint())
                    y += zigzag(drawing.varint())
                    points += x * scale
                    points += y * scale
                }
            }
            finish()
        }
    }
    return TileShape(parts, tags)
}

private fun zigzag(n: Long) = (n ushr 1) xor -(n and 1)

/** Steps through the fields of a Protocol Buffers message. */
private class Fields(private val bytes: ByteArray, private var at: Int, private val end: Int) {
    var field = 0; private set

    /** The value of a number field. */
    var number = 0L; private set
    private var from = 0
    private var until = 0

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
    fun text() = bytes.decodeToString(from, until)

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
