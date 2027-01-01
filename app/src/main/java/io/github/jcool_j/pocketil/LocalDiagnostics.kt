package io.github.jcool_j.pocketil

/** Closed set of diagnostic fields. No raw log, build fingerprint, filenames,
 * identifiers, query text, hardware model, fix, transit dates or trip details. */
internal data class LocalDiagnostics(
    val appCode: Long, val androidApi: Int, val lowMemoryDevice: Boolean,
    val map: Boolean, val directory: Boolean, val car: Boolean, val transit: Boolean,
    val databaseOpen: Boolean, val fts: Boolean, val spatialIndex: Boolean,
) {
    fun encode(): ByteArray = buildString {
        appendLine("PocketIL diagnostics 1")
        appendLine("appCode=$appCode")
        appendLine("androidApi=$androidApi")
        appendLine("lowRam=$lowMemoryDevice")
        appendLine("map=$map directory=$directory routing=$car transit=$transit")
        appendLine("sqliteOpen=$databaseOpen fts5=$fts rtree=$spatialIndex")
    }.toByteArray()
}
