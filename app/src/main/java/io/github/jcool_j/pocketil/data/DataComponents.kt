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
        val record = File(root, PackSwapper.COMPONENTS)
        val old = if (record.isFile && record.length() in 1..512) record.readLines() else emptyList()
        val route = File(root, PackSwapper.ROUTING)
        val newRoute = File(stage, PackSwapper.ROUTING)
        check(newRoute.mkdir())
        for (name in names) {
            val expected = release.hashes.getValue(name)
            val out = File(stage, name)
            if (name == ROUTE_ZIP) {
                if (old.size == 5 && old.first() == "PocketIL components 1" && old[3] == expected &&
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
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > entry.size) throw IOException("Invalid entry length")
                            output.write(buffer, 0, n)
                        }
                        if (total != entry.size) throw IOException("Truncated entry")
                    }
                }
            }
        }
    }
}
