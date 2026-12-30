package com.forreal.ipsw

import java.io.File
import java.util.zip.ZipException
import java.util.zip.ZipFile

data class Item(
    val name: String,
    val path: String,
    val size: Long,
    val isDir: Boolean,
    val volumeIndex: Int? = null
) {
    val key: String get() = volumeIndex?.let { "apfs:$it:$path" } ?: path
}

class SevenZip(nativeDir: String) {
    private val bin = File(nativeDir, "lib7zz.so").absolutePath

    @Volatile var process: Process? = null
    @Volatile var lastWarning: String? = null
        private set
    var onProgress: (String) -> Unit = {}

    private fun run(args: List<String>, onLine: (String) -> Unit): Int {
        val p = ProcessBuilder(listOf(bin) + args).redirectErrorStream(true).start()
        process = p
        try {
            p.outputStream.close()
            val percent = Regex("^\\s*\\d{1,3}%")
            val line = StringBuilder()
            fun emit() {
                val text = line.toString()
                line.setLength(0)
                val match = percent.find(text)
                if (match != null) onProgress(match.value.trim()) else onLine(text)
            }
            p.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val char = reader.read()
                    if (char < 0) break
                    when (char) {
                        10 -> emit()
                        13, 8 -> if (line.isNotBlank()) emit() else line.setLength(0)
                        else -> line.append(char.toChar())
                    }
                }
            }
            if (line.isNotEmpty()) emit()
            return p.waitFor()
        } finally {
            if (process === p) process = null
        }
    }

    internal fun isSafeEntry(raw: String): Boolean {
        if (raw.isBlank() || '\u0000' in raw) return false
        val path = raw.replace('\\', '/')
        if (path.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(path)) return false
        return path.split('/').none { it == ".." }
    }

    internal fun zipCentralDirectory(archive: File): List<Item> {
        val entries = ArrayList<Item>()
        ZipFile(archive).use { zip ->
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                val path = entry.name
                if (!isSafeEntry(path)) continue
                val directory = entry.isDirectory || path.endsWith("/")
                entries.add(
                    Item(
                        name = path.trimEnd('/').substringAfterLast('/'),
                        path = path.trimEnd('/'),
                        size = entry.size.coerceAtLeast(0L),
                        isDir = directory
                    )
                )
            }
        }
        return entries
    }

    private fun describeListWarning(code: Int, details: String): String {
        val crc = details.contains("CRC Failed", ignoreCase = true) ||
            details.contains("CRC error", ignoreCase = true)
        return when {
            crc -> "Daftar arsip berhasil dipulihkan, tetapi ada data dengan CRC tidak cocok. File yang rusak mungkin gagal diekstrak."
            details.isNotBlank() -> "Daftar arsip terbaca sebagian (7-Zip $code): ${details.takeLast(500)}"
            else -> "Daftar arsip terbaca sebagian (kode 7-Zip $code)."
        }
    }

    fun list(archive: File): List<Item> {
        require(archive.isFile) { "File arsip tidak ditemukan: ${archive.path}" }
        lastWarning = null
        val parsed = ArrayList<Item>()
        val log = StringBuilder()
        val fields = HashMap<String, String>()

        fun flush() {
            fields["Path"]?.let { rawPath ->
                if (isSafeEntry(rawPath)) {
                    val cleanPath = rawPath.replace('\\', '/').trimEnd('/')
                    if (cleanPath.isNotEmpty()) {
                        val directory = fields["Folder"] == "+" ||
                            fields["Attributes"]?.startsWith("D") == true ||
                            fields["Mode"]?.startsWith("d") == true ||
                            rawPath.endsWith("/") || rawPath.endsWith("\\")
                        parsed.add(
                            Item(
                                name = cleanPath.substringAfterLast('/'),
                                path = cleanPath,
                                size = fields["Size"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                                isDir = directory
                            )
                        )
                    }
                } else {
                    if (log.length < 3000) log.appendLine("Path arsip dilewati karena tidak aman: $rawPath")
                }
            }
            fields.clear()
        }

        val code = run(
            listOf("l", "-slt", "-ba", "-sccUTF-8", "-p-", "-bsp0", "--", archive.absolutePath)
        ) { line ->
            val split = line.indexOf(" = ")
            when {
                line.isBlank() -> flush()
                split > 0 -> fields[line.substring(0, split)] = line.substring(split + 3)
                log.length < 3000 -> log.appendLine(line)
            }
        }
        flush()

        if (code > 1 || parsed.isEmpty()) {
            val fallback = runCatching { zipCentralDirectory(archive) }.getOrNull()
            if (!fallback.isNullOrEmpty()) {
                lastWarning = describeListWarning(code, log.toString().trim())
                return fallback
            }
        }

        if (parsed.isNotEmpty()) {
            if (code > 1) lastWarning = describeListWarning(code, log.toString().trim())
            return parsed.distinctBy { it.path }
        }

        if (code != 0) {
            val detail = log.toString().trim().ifBlank { "Tidak ada detail tambahan dari 7-Zip." }
            val crc = detail.contains("CRC Failed", ignoreCase = true)
            error(
                if (crc) "Data arsip rusak atau tidak lengkap (CRC tidak cocok). File ini tidak dapat dibaca dengan aman.\\n\\n$detail"
                else "7-Zip gagal membaca arsip (kode $code).\\n\\n$detail"
            )
        }
        return parsed
    }

    private fun validateEntry(entry: String) {
        require(isSafeEntry(entry)) { "Path di dalam arsip tidak aman: $entry" }
    }

    fun clearWarning() {
        lastWarning = null
    }

    /**
     * ZIP central-directory fallback. ZipFile validates the entry CRC only at the end
     * of the stream, so a complete payload with a mismatched CRC can still be recovered.
     * Recovery is accepted only when the actual byte count matches the declared size.
     */
    internal fun extractZipBestEffort(
        archive: File,
        entry: String,
        dest: File,
        keepPaths: Boolean
    ): Boolean {
        var output: File? = null
        return try {
            ZipFile(archive).use { zip ->
                val zipEntry = zip.getEntry(entry) ?: return@use false
                if (!isSafeEntry(zipEntry.name)) return@use false
                if (zipEntry.isDirectory) {
                    val directory = if (keepPaths) File(dest, zipEntry.name) else dest
                    return@use directory.mkdirs() || directory.isDirectory
                }
                val clean = zipEntry.name.replace('\\', '/')
                val candidate = if (keepPaths) File(dest, clean) else File(dest, clean.substringAfterLast('/'))
                val base = dest.canonicalFile
                val target = candidate.canonicalFile
                if (!target.path.startsWith(base.path + File.separator)) return@use false
                target.parentFile?.mkdirs()
                output = target
                var crcMessage: String? = null
                val computedCrc = java.util.zip.CRC32()
                try {
                    zip.getInputStream(zipEntry).use { input ->
                        target.outputStream().buffered().use { outputStream ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = try {
                                    input.read(buffer)
                                } catch (error: ZipException) {
                                    if (error.message.orEmpty().contains("CRC", ignoreCase = true)) {
                                        crcMessage = error.message
                                        break
                                    }
                                    throw error
                                }
                                if (count < 0) break
                                if (count > 0) {
                                    outputStream.write(buffer, 0, count)
                                    computedCrc.update(buffer, 0, count)
                                }
                            }
                        }
                    }
                } catch (error: ZipException) {
                    if (error.message.orEmpty().contains("CRC", ignoreCase = true)) {
                        crcMessage = error.message
                    } else {
                        throw error
                    }
                }
                val expectedSize = zipEntry.size
                if (expectedSize >= 0L && target.length() != expectedSize) {
                    target.delete()
                    return@use false
                }
                val crcMismatch = zipEntry.crc >= 0L && computedCrc.value != zipEntry.crc
                if (crcMessage != null || crcMismatch) {
                    lastWarning = "File berhasil dipulihkan, tetapi CRC tidak cocok: ${zipEntry.name}. Periksa file sebelum digunakan."
                }
                true
            }
        } catch (_: Exception) {
            output?.delete()
            false
        }
    }

    /** keepPaths=false: single file; true: folder with its structure. */
    fun extract(archive: File, entry: String, dest: File, keepPaths: Boolean) {
        lastWarning = null
        validateEntry(entry)
        check(archive.isFile) { "Arsip tidak ditemukan: ${archive.path}" }
        dest.mkdirs()
        val log = ArrayDeque<String>()
        val code = run(
            listOf(
                if (keepPaths) "x" else "e",
                "-y", "-spd", "-p-", "-bsp0", "-o" + dest.absolutePath,
                "--", archive.absolutePath, entry
            )
        ) { line ->
            log.addLast(line)
            if (log.size > 16) log.removeFirst()
        }
        if (code > 1) {
            if (extractZipBestEffort(archive, entry, dest, keepPaths)) return
            val partial = if (keepPaths) File(dest, entry) else File(dest, entry.substringAfterLast('/'))
            partial.delete()
            val details = log.joinToString("\\n").takeLast(1800)
            val crc = details.contains("CRC Failed", ignoreCase = true) ||
                details.contains("CRC error", ignoreCase = true)
            error(
                if (crc) "CRC tidak cocok saat mengekstrak '$entry'. Data file kemungkinan rusak atau unduhannya tidak lengkap.\\n\\n$details"
                else "7-Zip gagal mengekstrak '$entry' (kode $code).\\n\\n$details"
            )
        }
    }

    fun extractAll(archive: File, dest: File) {
        check(archive.isFile) { "Arsip tidak ditemukan: ${archive.path}" }
        dest.mkdirs()
        val log = ArrayDeque<String>()
        val code = run(
            listOf("x", "-y", "-p-", "-bsp0", "-o" + dest.absolutePath, "--", archive.absolutePath)
        ) { line ->
            log.addLast(line)
            if (log.size > 16) log.removeFirst()
        }
        if (code > 1) {
            val entries = runCatching { zipCentralDirectory(archive) }.getOrNull().orEmpty()
            if (entries.isNotEmpty()) {
                var recovered = 0
                var skipped = 0
                entries.forEach { entry ->
                    if (entry.isDir) {
                        val folder = File(dest, entry.path).canonicalFile
                        if (folder.path.startsWith(dest.canonicalPath + File.separator)) {
                            folder.mkdirs()
                        }
                    } else if (extractZipBestEffort(archive, entry.path, dest, true)) {
                        recovered++
                    } else {
                        skipped++
                    }
                }
                if (recovered > 0) {
                    lastWarning = "Ekstraksi pemulihan ZIP selesai: $recovered file dipulihkan, $skipped file dilewati. Periksa file yang memiliki CRC tidak cocok."
                    return
                }
            }
            val details = log.joinToString("\\n").takeLast(1800)
            error("Ekstraksi arsip tidak lengkap (7-Zip $code).\\n\\n$details")
        }
    }

    fun update(archive: File, staging: File, entry: String) {
        validateEntry(entry)
        val p = ProcessBuilder(
            bin, "a", "-tzip", "-y", "-spd", "-p-", "--", archive.absolutePath, entry
        ).directory(staging).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val code = p.waitFor()
        if (code > 1) error("7-Zip gagal memperbarui arsip ($code): ${log.takeLast(900)}")
    }
}
