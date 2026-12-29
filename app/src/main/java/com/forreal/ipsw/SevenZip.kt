package com.forreal.ipsw

import java.io.File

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
    var onProgress: (String) -> Unit = {}

    private fun run(args: List<String>, onLine: (String) -> Unit): Int {
        val p = ProcessBuilder(listOf(bin) + args).redirectErrorStream(true).start()
        process = p
        p.outputStream.close()
        val percent = Regex("^\\s*\\d{1,3}%")
        val line = StringBuilder()
        fun emit() {
            val text = line.toString(); line.setLength(0)
            val m = percent.find(text)
            if (m != null) onProgress(m.value.trim()) else onLine(text)
        }
        // 7-Zip redraws progress with \r or backspaces, so split on those too.
        p.inputStream.bufferedReader().use { r ->
            while (true) {
                val c = r.read()
                if (c < 0) break
                if (c == 10) emit() else if (c == 13 || c == 8) { if (line.isNotBlank()) emit() else line.setLength(0) }
                else line.append(c.toChar())
            }
        }
        if (line.isNotEmpty()) emit()
        val code = p.waitFor()
        process = null
        return code
    }

    fun list(archive: File): List<Item> {
        val out = ArrayList<Item>()
        val log = StringBuilder()
        val f = HashMap<String, String>()
        fun flush() {
            f["Path"]?.let { path ->
                val dir = f["Folder"] == "+" || f["Attributes"]?.startsWith("D") == true ||
                    f["Mode"]?.startsWith("d") == true
                out.add(Item(path.substringAfterLast('/'), path, f["Size"]?.toLongOrNull() ?: 0, dir))
            }
            f.clear()
        }
        val code = run(listOf("l", "-slt", "-ba", "-sccUTF-8", "-p", "--", archive.path)) { line ->
            val i = line.indexOf(" = ")
            if (line.isBlank()) flush()
            else if (i > 0) f[line.substring(0, i)] = line.substring(i + 3)
            else if (log.length < 600) log.appendLine(line)
        }
        flush()
        if (out.isEmpty() && code != 0) error("7-Zip ($code): $log")
        return out
    }

    /** keepPaths=false: single file; true: folder with its structure. */
    fun extract(archive: File, entry: String, dest: File, keepPaths: Boolean) {
        dest.mkdirs()
        val log = ArrayDeque<String>()
        val code = run(listOf(if (keepPaths) "x" else "e", "-y", "-spd", "-p", "-bsp1", "-o" + dest.path,
            "--", archive.path, entry)) { log.addLast(it); if (log.size > 8) log.removeFirst() }
        if (code > 1) error("7-Zip ($code): " + log.joinToString("\n"))
    }

    fun extractAll(archive: File, dest: File) {
        val log = ArrayDeque<String>()
        val code = run(listOf("x", "-y", "-p", "-bsp1", "-o" + dest.path, "--", archive.path)) {
            log.addLast(it); if (log.size > 8) log.removeFirst() }
        if (code > 1) error("7-Zip ($code): " + log.joinToString("\n"))
    }

    fun update(archive: File, staging: File, entry: String) {
        val p = ProcessBuilder(bin, "a", "-tzip", "-y", "-spd", "--", archive.absolutePath, entry)
            .directory(staging).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        if (p.waitFor() > 1) error(log.takeLast(500))
    }
}
