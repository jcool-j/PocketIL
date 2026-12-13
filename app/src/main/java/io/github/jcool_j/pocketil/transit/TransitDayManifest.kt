package io.github.jcool_j.pocketil.transit

import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDate

/** A verified generation will come from a trusted manifest source. A local
 * SHA-256 checks integrity, not who authored or licensed the dataset. */
internal data class TransitDayDigest(val size: Long, val sha256: String) {
    init {
        require(size in 16..PackedTransitDaySource.MAX_DAY_BYTES)
        require(sha256.matches(Regex("[a-f0-9]{64}")))
    }

    fun readVerified(file: File, decode: (InputStream) -> List<TransitPattern>): List<TransitPattern> {
        require(file.isFile && file.length() == size) { "Timetable size mismatch" }
        val md = MessageDigest.getInstance("SHA-256")
        val result = DigestInputStream(file.inputStream(), md).use(decode)
        val expected = ByteArray(32) { sha256.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        require(MessageDigest.isEqual(expected, md.digest())) { "Timetable digest mismatch" }
        return result
    }
}

internal class TransitDayManifest(val first: LocalDate, val last: LocalDate, entries: Map<LocalDate, TransitDayDigest>) {
    private val byDate = entries.toMap()
    init {
        require(first <= last && last.toEpochDay() - first.toEpochDay() < 100)
        require(byDate.size.toLong() == last.toEpochDay() - first.toEpochDay() + 1 && byDate.keys.all { it in first..last })
    }
    fun digest(date: LocalDate): TransitDayDigest = requireNotNull(byDate[date]) { "Date not in timetable manifest" }
}
