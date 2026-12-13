package io.github.jcool_j.pocketil.transit

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Random-access PIGM v1 geometry, opened from the verified generation only.
 * This exposes the full trip shape. A displayed leg still needs stop-aligned
 * clipping; a missing shape must not fall back to an invented segment. */
internal class TransitGeometryIndex private constructor(private val file: RandomAccessFile) : Closeable {
    private val dataStart: Long
    private val offsets: LongArray

    init {
        val head = ByteArray(12).also(file::readFully)
        val header = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        require(header.int == 0x4d474950 && header.int == 1) { "Unsupported ride geometry" }
        val count = header.int
        require(count in 1..1_000_000)
        dataStart = 12 + 8L * (count + 1)
        require(file.length() > dataStart)
        val payloadSize = file.length() - dataStart
        offsets = LongArray(count + 1) { java.lang.Long.reverseBytes(file.readLong()) }
        require(offsets.first() == 0L && offsets.last() == payloadSize)
        for (i in 0 until offsets.lastIndex) require(offsets[i+1] - offsets[i] in 3L..1_000_010L)
    }

    @Synchronized
    fun load(shape: Int): List<TransitCoordinate>? {
        if (shape == -1) return null
        require(shape in 0 until offsets.lastIndex)
        val size = (offsets[shape+1] - offsets[shape]).toInt()
        val data = ByteArray(size)
        file.seek(dataStart + offsets[shape]); file.readFully(data)
        var position = 0
        fun varint(): Int {
            var value = 0
            for (shift in 0..28 step 7) {
                require(position < size)
                val byte = data[position++].toInt() and 255
                require(shift < 28 || byte <= 7)
                value = value or ((byte and 127) shl shift)
                if (byte < 128) return value
            }
            error("Invalid ride geometry delta")
        }
        fun delta() = varint().let { (it ushr 1) xor -(it and 1) }
        val count = varint()
        require(count in 1..100_000 && count <= (size-position)/2)
        var lat = 0L; var lon = 0L
        val result = List(count) {
            lat += delta(); lon += delta()
            require(lat in -90_000_000L..90_000_000L && lon in -180_000_000L..180_000_000L)
            TransitCoordinate(lat / 1_000_000.0, lon / 1_000_000.0)
        }
        require(position == size)
        return result
    }

    override fun close() = file.close()

    companion object {
        fun open(path: File): TransitGeometryIndex {
            val file = RandomAccessFile(path,"r")
            return try { TransitGeometryIndex(file) } catch (e: Exception) { file.close(); throw e }
        }
    }
}
