package io.github.jcool_j.pocketil.transit

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.lang.Integer.reverseBytes
import java.lang.Short.reverseBytes as reverseShort

/** Query only the exact trip's fare keys, via positioned reads. No fare table
 * is loaded at startup. The caller must verify the generation before opening. */
internal class CompactFareIndex private constructor(private val file: RandomAccessFile) : Closeable {
    private val width: Int
    private val prices: Int
    private val groups: Int
    private val entries: Int
    private val groupsAt: Long
    private val destAt: Long
    private val faresAt: Long

    init {
        require(file.readInt() == 0x50494652 && int() == 1)
        width = int(); prices = int(); groups = int(); entries = int()
        require(width == 2 || width == 4)
        require(prices in 0..65535 && groups in 0..2_000_000 && entries in 0..4_000_000)
        groupsAt = 24L + prices * 4L
        destAt = groupsAt + groups * 20L
        faresAt = destAt + entries * width.toLong()
        require(faresAt + entries * 2L == file.length())
    }

    @Synchronized
    fun publishedPrice(operator: Int, route: Int, from: Int?, to: Int?): TransitStandardFare? {
        require(operator > 0 && route > 0 && (from == null || from > 0) && (to == null || to > 0))
        val candidates = mutableListOf<Int>()
        for (agency in listOf(0, operator)) {
            exact(agency, route, 0, 0)?.let(candidates::add)
            if (from != null && to != null) {
                exact(agency, route, from, to)?.let(candidates::add)
                exact(agency, 0, from, to)?.let(candidates::add)
            }
        }
        // Until precedence is verified for overlapping source rules, do not
        // guess, even when one of those rules does have a known price.
        return resolveStandardFare(candidates.toIntArray()) { id ->
            if (id == 0) null else {
                file.seek(24L + (id - 1) * 4L)
                TransitStandardFare(int(), "ILS")
            }
        }
    }

    private fun exact(agency: Int, route: Int, origin: Int, destination: Int): Int? {
        var lo = 0; var hi = groups - 1
        while (lo <= hi) {
            val i = (lo + hi) ushr 1
            file.seek(groupsAt + i * 20L)
            val a = int(); val r = int(); val o = int()
            val cmp = if (a != agency) a.compareTo(agency) else if (r != route) r.compareTo(route) else o.compareTo(origin)
            when {
                cmp < 0 -> lo = i + 1
                cmp > 0 -> hi = i - 1
                else -> {
                    val start = int(); val count = int()
                    require(start in 0..entries && count in 1..(entries - start))
                    var lower = start; var upper = start + count - 1
                    while (lower <= upper) {
                        val j = (lower + upper) ushr 1
                        file.seek(destAt + j.toLong() * width)
                        val value = if (width == 2) short() else int()
                        when {
                            value < destination -> lower = j + 1
                            value > destination -> upper = j - 1
                            else -> {
                                file.seek(faresAt + j * 2L)
                                return short().also { require(it in 0..prices) }
                            }
                        }
                    }
                    return null
                }
            }
        }
        return null
    }

    private fun int() = reverseBytes(file.readInt())
    private fun short() = reverseShort(file.readShort()).toInt() and 65535
    @Synchronized override fun close() = file.close()

    companion object {
        fun open(path: File): CompactFareIndex {
            val file = RandomAccessFile(path, "r")
            try { return CompactFareIndex(file) }
            catch (t: Throwable) { file.close(); throw t }
        }
    }
}
