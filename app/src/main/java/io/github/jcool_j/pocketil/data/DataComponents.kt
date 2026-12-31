package io.github.jcool_j.pocketil.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.zip.ZipFile

/** A single release is the compatibility set. SHA-256 asset digests are the
 * independent component versions. The installed graph has also been unzipped,
 * so its content fingerprint is stored beside the versions in the transaction. */
internal object DataComponents {
    const val ROUTE_ZIP = "israel_routing.zip"
    val names = listOf(PackSwapper.DB, PackSwapper.MAP, ROUTE_ZIP)
    private val digest = Regex("[0-9a-f]{64}")

    fun supported(release: DataDownloader.DataVersion) = names.all {
        it in release.files && release.hashes[it]?.matches(digest) == true
    }

    private fun installed(root: File): List<String>? {
        val f = File(root, PackSwapper.COMPONENTS)
        if (!f.isFile || f.length() !in 1..512) return null
        return f.readLines().takeIf { lines ->
            lines.size == 5 && lines.first() == "PocketIL components 1" &&
                lines.drop(1).all { digest.matches(it) }
        }
    }

    /** Lightweight update notice only. Installation still hashes the actual files,
     * even if a publisher replaces one asset without changing the release tag. */
    fun pending(root: File, release: DataDownloader.DataVersion): List<String>? {
        if (!supported(release) || File(root, PackSwapper.MARKER).exists()) return null
        val old = installed(root) ?: return null
        return names.filterIndexed { index, name ->
            val path = if (name == ROUTE_ZIP) "${PackSwapper.ROUTING}/properties" else name
            old[index + 1] != release.hashes[name] || !File(root, path).isFile
        }
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

    fun sha(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val b = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(b)
                if (n < 0) break
                md.update(b, 0, n)
            }
        }
        return md.hex()
    }

    private fun graphHash(dir: File): String? {
        if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) || !File(dir, "properties").isFile) return null
        val md = MessageDigest.getInstance("SHA-256")
        for (f in dir.listFiles()?.sortedBy { it.name } ?: return null) {
            if (!Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS)) return null
            md.update(f.name.toByteArray())
            md.update(0)
            md.update(sha(f).toByteArray())
        }
        return md.hex()
    }

    private fun reuse(source: File, dest: File) {
        try {
            Files.createLink(dest.toPath(), source.toPath())
        } catch (_: Exception) {
            PackSpace.requireRoom(dest.parentFile!!.usableSpace, source.length())
            source.copyTo(dest)
        }
    }

    /** Never write a download over live data. Missing legacy metadata allows
     * direct hashing for ordinary files and requires a fresh graph once. */
    suspend fun stage(root: File, stage: File, release: DataDownloader.DataVersion,
                      fetch: suspend (String, File) -> Boolean) {
        require(supported(release) && stage.isDirectory && stage.list()?.isEmpty() == true)
        val old = installed(root)
        val route = File(root, PackSwapper.ROUTING)
        val newRoute = File(stage, PackSwapper.ROUTING)
        check(newRoute.mkdir())
        for (name in names) {
            val expected = release.hashes.getValue(name)
            val out = File(stage, name)
            if (name == ROUTE_ZIP) {
                if (old != null && old[3] == expected &&
                    old[4] == graphHash(route)) {
                    for (file in checkNotNull(route.listFiles())) reuse(file, File(newRoute, file.name))
                    check(graphHash(newRoute) == old[4])
                    continue
                }
            } else {
                val source = File(root, name)
                if (Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS) && sha(source) == expected) {
                    reuse(source, out)
                    continue
                }
            }
            PackSpace.requireRoom(root.usableSpace, release.sizes[name] ?: 0L)
            if (!fetch(name, out) || sha(out) != expected) throw IOException("Component verification failed")
            if (name == ROUTE_ZIP) {
                extract(out, newRoute, graphOnly = true)
                check(out.delete())
            }
        }
        val lines = listOf("PocketIL components 1") + names.map { release.hashes.getValue(it) } +
            checkNotNull(graphHash(newRoute))
        File(stage, PackSwapper.COMPONENTS).writeText(lines.joinToString("\n"))
    }

    /** PMTiles v3 has four little-endian offset/length pairs. Sections may
     * appear in different orders and a small map can omit its leaf directory. */
    fun validMap(map: File): Boolean {
        val size = map.length()
        if (!map.isFile || size < 127) return false
        val header = ByteArray(127)
        map.inputStream().use { java.io.DataInputStream(it).readFully(header) }
        if (String(header, 0, 7, Charsets.US_ASCII) != "PMTiles" || header[7] != 3.toByte()) return false
        val fields = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (section in 0..3) {
            val offset = fields.getLong(8 + 16 * section)
            val length = fields.getLong(16 + 16 * section)
            if (length == 0L && section in 1..2) continue
            if (offset !in 127L until size || length !in 1L..(size - offset)) return false
        }
        return true
    }

    /** Check the exact car CH format used by the pipeline without opening a
     * second country-sized graph while the previous one is still in memory. */
    fun validCarGraph(folder: File): Boolean =
        listOf("properties", "turn_costs", "nodes", "edges", "location_index", "nodes_ch_car",
            "shortcuts_car", "edgekv_vals", "edgekv_keys", "geometry").all { name ->
            val file = File(folder, name)
            if (!file.isFile || file.length() <= 100) return@all false
            java.io.DataInputStream(file.inputStream()).use { input ->
                input.readInt() == 0x00024748 && input.readLong() == file.length() - 100
            }
        }

    /** Fresh, private staging only. Accept flat GraphHopper files exclusively.
     * Canonical prefix tests alone also match a sibling such as data_pack_tmp2. */
    fun extract(archive: File, stage: File, graphOnly: Boolean = false) {
        val graph = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")
        val seen = mutableSetOf<String>()
        var available = stage.usableSpace
        ZipFile(archive).use { zip ->
            for (entry in zip.entries()) {
                val name = entry.name
                if (!graphOnly && name == PackSwapper.ROUTING + "/" && entry.isDirectory) continue
                val valid = if (graphOnly) name.matches(graph) else
                    name == PackSwapper.DB || name == PackSwapper.MAP ||
                        (name.startsWith(PackSwapper.ROUTING + "/") && name.substringAfter('/').matches(graph))
                if (!valid || entry.isDirectory || !seen.add(name) || seen.size > 512 || entry.size < 0)
                    throw IOException("Invalid offline package entry")
                PackSpace.requireRoom(available, entry.size)
                available -= entry.size
                val target = File(stage, name)
                target.parentFile!!.mkdirs()
                check(target.createNewFile())
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        val crc = java.util.zip.CRC32()
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > entry.size) throw IOException("Invalid entry length")
                            crc.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                        if (total != entry.size || crc.value != entry.crc) throw IOException("Corrupt entry")
                    }
                }
            }
        }
    }
}
