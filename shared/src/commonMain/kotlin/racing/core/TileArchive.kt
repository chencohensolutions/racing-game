package racing.core

/** A piece of a file: [length] bytes from [offset] on. */
class FilePart(val offset: Long, val length: Int)

/**
 * Finds single map tiles in a PMTiles file: one huge file on a server with the map tiles of the whole world.
 * A phone only asks for the few parts it needs. The specification: https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md
 *
 * Start with [start], give it to [read], then follow [find] from directory to directory until it gives a tile.
 */
class TileArchive private constructor(val root: FilePart, private val leaves: Long, private val tiles: Long) {
    /** Where to look next. When [isTile] is false, it is another directory. */
    class Step(val part: FilePart, val isTile: Boolean)

    /** Looks for a tile in a directory, which must be unpacked with gzip first. Null when the file doesn't have it. */
    fun find(directory: ByteArray, zoom: Int, tile: MapTile): Step? {
        val wanted = numberOf(zoom, tile)
        try {
            val numbers = Numbers(directory)
            val count = numbers.next().toInt()
            require(count in 0..directory.size) { "Not a directory" }
            val ids = LongArray(count)
            var id = 0L
            for (i in 0 until count) { id += numbers.next(); ids[i] = id }
            val runs = LongArray(count) { numbers.next() }
            val lengths = LongArray(count) { numbers.next() }
            var best = -1
            var offset = 0L
            for (i in 0 until count) {
                val value = numbers.next()
                // 0 means: right after the one before.
                val at = if (value == 0L && i > 0) offset + lengths[i - 1] else value - 1
                if (ids[i] <= wanted) { best = i; offset = at } else break
            }
            if (best < 0) return null
            val length = lengths[best].toInt()
            if (runs[best] == 0L) return Step(FilePart(leaves + offset, length), isTile = false)
            return if (wanted < ids[best] + runs[best]) Step(FilePart(tiles + offset, length), isTile = true) else null
        } catch (e: IndexOutOfBoundsException) {
            throw IllegalArgumentException("Not a directory", e)
        }
    }

    private class Numbers(private val bytes: ByteArray) {
        private var at = 0

        fun next(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val byte = bytes[at++].toInt()
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte >= 0) return value
                shift += 7
            }
        }
    }

    companion object {
        /** The first part of every such file. */
        val start = FilePart(0, 127)

        /** Throws [IllegalArgumentException] when this isn't the start of such a file. */
        fun read(header: ByteArray): TileArchive {
            require(header.size >= 127 && header.copyOf(7).decodeToString() == "PMTiles" && header[7].toInt() == 3) { "Not a tile archive" }
            fun number(at: Int): Long {
                var value = 0L
                for (k in 7 downTo 0) value = value shl 8 or (header[at + k].toLong() and 0xff)
                return value
            }
            return TileArchive(FilePart(number(8), number(16).toInt()), number(40), number(56))
        }

        /** Tiles are numbered along a Hilbert curve, zoom level after zoom level. */
        internal fun numberOf(zoom: Int, tile: MapTile): Long {
            var number = 0L
            for (z in 0 until zoom) number += 1L shl (2 * z)
            var x = tile.x
            var y = tile.y
            var s = 1 shl (zoom - 1)
            while (s > 0) {
                val rx = if (x and s != 0) 1 else 0
                val ry = if (y and s != 0) 1 else 0
                number += s.toLong() * s * (3 * rx xor ry)
                if (ry == 0) {
                    if (rx == 1) {
                        x = s - 1 - (x and (s - 1))
                        y = s - 1 - (y and (s - 1))
                    }
                    val t = x; x = y; y = t
                }
                s = s shr 1
            }
            return number
        }
    }
}
