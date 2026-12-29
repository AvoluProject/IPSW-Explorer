package com.forreal.ipsw

import android.app.Activity
import android.app.AlertDialog
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Typeface
import android.widget.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

fun Activity.special(file: File): Boolean {
    val head = ByteArray(16)
    file.inputStream().use { it.read(head) }
    val sig = String(head, Charsets.ISO_8859_1)
    val magic = ByteBuffer.wrap(head).int
    fun safe(run: () -> Unit): Boolean {
        runCatching(run).onFailure { Toast.makeText(this, "Gagal dibuka: ${it.message}", Toast.LENGTH_LONG).show() }
        return true
    }
    return when {
        sig.startsWith("SQLite format 3") -> safe { sqlite(file) }
        sig.startsWith("BOMStore") -> safe { assets(file) }
        sig.startsWith("caff") -> safe {
            val wav = File(cacheDir, file.nameWithoutExtension + ".wav")
            cafToWav(file, wav); preview(wav)
        }
        file.extension.lowercase() in setOf("ttf", "otf", "ttc") -> safe {
            val sample = TextView(this).apply {
                typeface = Typeface.createFromFile(file); textSize = 26f; setPadding(40, 30, 40, 30)
                text = "ABCDEFGHIJKLM\nNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 !?&@\n\nCepat, rubah cokelat melompat."
            }
            AlertDialog.Builder(this).setTitle(file.name).setView(ScrollView(this).apply { addView(sample) })
                .setPositiveButton("OK", null).show()
        }
        magic == 0xCFFAEDFE.toInt() || magic == 0xCAFEBABE.toInt() -> safe { show(file.name, machO(file)) }
        else -> false
    }
}

private fun Activity.show(title: String, body: String) {
    val v = TextView(this).apply { text = body; textSize = 11f; typeface = Typeface.MONOSPACE
        setTextIsSelectable(true); setPadding(32, 16, 32, 16) }
    AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(v) })
        .setPositiveButton("OK", null).show()
}

private fun Activity.sqlite(file: File) {
    check(file.length() < 300_000_000) { "Database terlalu besar" }
    // Work on a copy, with a no-op error handler: the default one deletes corrupt databases.
    val copy = file.copyTo(File(cacheDir, "view.db"), true)
    File(copy.path + "-wal").delete(); File(copy.path + "-shm").delete()
    File(file.path + "-wal").takeIf { it.exists() }?.copyTo(File(copy.path + "-wal"))
    val db = SQLiteDatabase.openDatabase(copy.path, null,
        SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS, DatabaseErrorHandler { })
    val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name", null).use { c ->
        generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }
    AlertDialog.Builder(this).setTitle(file.name).setItems(tables.toTypedArray()) { _, i ->
        val body = runCatching {
            db.rawQuery("SELECT * FROM \"${tables[i].replace("\"", "\"\"")}\" LIMIT 200", null).use { c ->
                val out = StringBuilder(c.columnNames.joinToString(" | ")).appendLine()
                while (c.moveToNext() && out.length < 80000) out.appendLine((0 until c.columnCount).joinToString(" | ") {
                    if (c.getType(it) == Cursor.FIELD_TYPE_BLOB) "<blob ${c.getBlob(it).size}>" else c.getString(it).orEmpty().take(200)
                })
                out.toString()
            }
        }.getOrElse { it.message ?: "Gagal" }
        show(tables[i], body)
    }.setPositiveButton("Tutup", null).show()
}

/** CAF (LPCM or IMA4) to 16-bit WAV. */
private fun cafToWav(src: File, out: File) {
    check(src.length() < 60_000_000) { "Audio terlalu besar" }
    val b = ByteBuffer.wrap(src.readBytes())
    var pos = 8
    var rate = 0; var fmt = ""; var flags = 0; var ch = 0; var bits = 0
    while (pos + 12 <= b.limit()) {
        val type = String(b.array(), pos, 4); var size = b.getLong(pos + 4); pos += 12
        if (size < 0 || size > b.limit() - pos) size = (b.limit() - pos).toLong()
        if (type == "desc") {
            rate = b.getDouble(pos).toInt(); fmt = String(b.array(), pos + 8, 4)
            flags = b.getInt(pos + 12); ch = b.getInt(pos + 24); bits = b.getInt(pos + 28)
        } else if (type == "data") {
            check(ch in 1..8) { "Header CAF tidak valid" }
            val start = pos + 4; val len = size.toInt() - 4
            val pcm = when (fmt) {
                "lpcm" -> {
                    val w = bits / 8
                    check(w in 2..4) { "PCM $bits-bit belum didukung" }
                    val little = flags and 2 != 0
                    b.order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                    ShortArray(len / w) { i ->
                        val at = start + i * w
                        if (flags and 1 != 0) (b.getFloat(at).coerceIn(-1f, 1f) * 32767).toInt().toShort()
                        else b.getShort(if (little) at + w - 2 else at)
                    }
                }
                "ima4" -> ima4(b.array(), start, len, ch)
                else -> error("Codec CAF '$fmt' belum didukung")
            }
            val h = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(ch.toShort()).putInt(rate).putInt(rate * ch * 2)
                .putShort((ch * 2).toShort()).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
            pcm.forEach { h.putShort(it) }
            out.writeBytes(h.array())
            return
        }
        pos += size.toInt()
    }
    error("Data audio tidak ditemukan")
}

private fun ima4(d: ByteArray, start: Int, len: Int, ch: Int): ShortArray {
    val steps = intArrayOf(7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767)
    val shift = intArrayOf(-1,-1,-1,-1,2,4,6,8)
    val packets = len / (34 * ch)
    val out = ShortArray(packets * 64 * ch)
    for (p in 0 until packets) for (c in 0 until ch) {
        var at = start + (p * ch + c) * 34
        val head = ((d[at].toInt() shl 8) or (d[at + 1].toInt() and 255))
        var value = (head and 0x7F.inv()).toShort().toInt()
        var index = (head and 0x7F).coerceAtMost(88)
        at += 2
        for (n in 0 until 64) {
            val x = (d[at + n / 2].toInt() shr (if (n % 2 == 0) 0 else 4)) and 15
            val s = steps[index]
            var diff = s shr 3
            if (x and 4 != 0) diff += s
            if (x and 2 != 0) diff += s shr 1
            if (x and 1 != 0) diff += s shr 2
            value = (if (x and 8 != 0) value - diff else value + diff).coerceIn(-32768, 32767)
            index = (index + shift[x and 7]).coerceIn(0, 88)
            out[(p * 64 + n) * ch + c] = value.toShort()
        }
    }
    return out
}

private fun machO(file: File): String = RandomAccessFile(file, "r").use { f ->
    val out = StringBuilder("Mach-O\n")
    fun read(at: Long, n: Int): ByteBuffer { val a = ByteArray(n); f.seek(at); f.readFully(a); return ByteBuffer.wrap(a) }
    val fat = read(0, 8)
    val offsets = if (fat.getInt(0) == 0xCAFEBABE.toInt()) {
        check(fat.getInt(4) in 1..20) { "Bukan Mach-O universal" }
        (0 until fat.getInt(4)).map { read(8L + it * 20 + 8, 4).int.toLong() }
    } else listOf(0L)
    for (base in offsets) {
        val h = read(base, 32).order(ByteOrder.LITTLE_ENDIAN)
        if (h.getInt(0) != 0xFEEDFACF.toInt()) continue
        val arch = if (h.getInt(4) == 0x0100000C) (if (h.getInt(8) and 0xFF == 2) "arm64e" else "arm64") else "cpu ${h.getInt(4)}"
        out.appendLine("\nArsitektur: $arch | tipe: ${h.getInt(12)}")
        val size = h.getInt(20)
        check(size in 0..4_000_000)
        val c = read(base + 32, size).order(ByteOrder.LITTLE_ENDIAN)
        var at = 0
        repeat(h.getInt(16)) {
            if (at + 8 > size) return@repeat
            val cmd = c.getInt(at); val len = c.getInt(at + 4)
            if (len < 8 || len > size - at) return@repeat
            if (cmd == 0xC || cmd == 0x80000018.toInt() || cmd == 0x8000001F.toInt())
                out.appendLine("  lib: " + String(c.array(), at + c.getInt(at + 8), len - c.getInt(at + 8)).trimEnd('\u0000'))
            if (cmd == 0x2C) out.appendLine("  terenkripsi: ${c.getInt(at + 16) != 0}")
            at += len
        }
    }
    out.toString()
}

/** Decompresses an IM4P payload when it is LZFSE or LZSS. */
fun decompress(src: File, nativeDir: String): String {
    val head = ByteArray(384)
    src.inputStream().use { it.read(head) }
    val text = String(head, Charsets.ISO_8859_1)
    val out = File(src.path + ".dec")
    if (text.startsWith("bvx")) {
        val p = ProcessBuilder(File(nativeDir, "liblzfse.so").path, "-decode", "-i", src.path, "-o", out.path)
            .redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { log }
    } else if (text.startsWith("complzss")) {
        val size = ByteBuffer.wrap(head).getInt(12)
        check(size in 1..200_000_000)
        src.inputStream().buffered().use { s -> out.outputStream().buffered().use { o ->
            repeat(384) { s.read() }
            val ring = ByteArray(4096) { 32 }
            var r = 4096 - 18; var flags = 0; var n = 0
            fun put(v: Int) { o.write(v); ring[r] = v.toByte(); r = (r + 1) and 4095; n++ }
            while (n < size) {
                flags = flags shr 1
                if (flags and 256 == 0) { val x = s.read(); if (x < 0) break; flags = x or 0xFF00 }
                val a = s.read(); if (a < 0) break
                if (flags and 1 != 0) put(a) else {
                    val c = s.read(); if (c < 0) break
                    val from = a or ((c and 0xF0) shl 4)
                    for (k in 0..(c and 15) + 2) put(ring[(from + k) and 4095].toInt() and 255)
                }
            }
        } }
    } else return "Payload tidak terkompresi LZFSE/LZSS (atau terenkripsi)"
    return "Terdekompresi -> ${out.name}"
}

/** Asset catalog: lists renditions, and can carve PNGs that are stored uncompressed. */
private fun Activity.assets(file: File) {
    check(file.length() < 80_000_000) { "File .car terlalu besar" }
    val data = file.readBytes()
    val raw = String(data, Charsets.ISO_8859_1) // one char per byte, so indexes match
    val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val names = StringBuilder()
    var count = 0
    var i = raw.indexOf("ISTC")
    while (i >= 0 && i + 168 <= data.size) {
        val name = raw.substring(i + 40, i + 168).substringBefore('\u0000')
        count++
        if (names.length < 60000) names.appendLine("$name  ${b.getInt(i + 12)}x${b.getInt(i + 16)}")
        i = raw.indexOf("ISTC", i + 4)
    }
    fun carve() {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "Download/IPSW_Explorer/${file.nameWithoutExtension}_aset")
        dir.mkdirs()
        var start = raw.indexOf("\u0089PNG\r\n")
        var n = 0
        while (start >= 0) {
            val end = raw.indexOf("IEND", start)
            if (end < 0 || end + 8 > data.size) break
            File(dir, "aset_${n++}.png").writeBytes(data.copyOfRange(start, end + 8))
            start = raw.indexOf("\u0089PNG\r\n", end + 8)
        }
        Toast.makeText(this, "$n PNG -> ${dir.path}", Toast.LENGTH_LONG).show()
    }
    AlertDialog.Builder(this).setTitle("${file.name}: $count aset").setMessage(names.toString())
        .setPositiveButton("Ekstrak PNG") { _, _ ->
            runCatching { carve() }.onFailure { Toast.makeText(this, "Gagal: ${it.message}", Toast.LENGTH_LONG).show() }
        }.setNegativeButton("Tutup", null).show()
}
