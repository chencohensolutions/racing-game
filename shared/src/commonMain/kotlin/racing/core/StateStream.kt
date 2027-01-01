package racing.core

/**
 * Writes values into bytes, or reads them back in the same order. Each call hands over the current value and
 * returns the value to keep, so one list of fields serves both ways and can never get out of step.
 */
internal class StateStream private constructor(private var data: ByteArray, private val writing: Boolean) {
    var at = 0; private set

    val isAtEnd: Boolean get() = at >= data.size

    fun byte(value: Int): Int {
        if (!writing) return data[at++].toInt()
        if (at == data.size) data = data.copyOf(data.size * 2)
        data[at++] = value.toByte()
        return value
    }

    fun flag(value: Boolean): Boolean = byte(if (value) 1 else 0) != 0

    fun int(value: Int): Int {
        var result = 0
        for (k in 0..3) result = result or ((byte(value shr (k * 8)) and 0xff) shl (k * 8))
        return if (writing) value else result
    }

    fun float(value: Float): Float {
        val bits = int(value.toRawBits())
        return if (writing) value else Float.fromBits(bits)
    }

    fun text(value: String): String {
        val bytes = value.encodeToByteArray()
        val size = int(bytes.size)
        if (writing) {
            for (b in bytes) byte(b.toInt())
            return value
        }
        require(size in 0..200) { "Text too long" }
        return ByteArray(size) { byte(0).toByte() }.decodeToString()
    }

    fun toBytes(): ByteArray = data.copyOf(at)

    companion object {
        fun writer() = StateStream(ByteArray(4096), true)
        fun reader(data: ByteArray) = StateStream(data, false)
    }
}
