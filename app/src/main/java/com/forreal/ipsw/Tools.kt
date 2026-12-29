package com.forreal.ipsw

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.text.InputType
import android.webkit.MimeTypeMap
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.io.RandomAccessFile

fun Activity.external(file: File, share: Boolean) {
    runCatching {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        val intent = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, file.name))
    }.onFailure { Toast.makeText(this, "Gagal: ${it.message}", Toast.LENGTH_LONG).show() }
}

/** Paged hex view. Bytes are overwritten in place, so the file size never changes. */
fun Activity.hex(file: File, writable: Boolean) {
    var offset = 0L
    val view = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f
        setPadding(24, 16, 24, 16); setTextIsSelectable(true) }
    fun load() = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val b = ByteArray(minOf(256L, f.length() - offset).toInt())
            f.seek(offset); f.readFully(b)
            view.text = "Offset 0x%X / 0x%X\n\n".format(offset, f.length()) + b.toList().chunked(8).mapIndexed { i, row ->
                "%08X  ".format(offset + i * 8) + row.joinToString(" ") { "%02X".format(it) }.padEnd(24) + " " +
                    row.map { val c = it.toInt(); if (c in 32..126) c.toChar() else '.' }.joinToString("")
            }.joinToString("\n")
        }
    }.onFailure { view.text = it.message }
    fun input(hint: String, done: (String) -> Unit) {
        val e = EditText(this).apply { this.hint = hint; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        AlertDialog.Builder(this).setView(e).setPositiveButton("OK") { _, _ ->
            runCatching { done(e.text.toString().trim()) }
                .onFailure { Toast.makeText(this, "Input tidak valid", Toast.LENGTH_SHORT).show() }
        }.setNegativeButton("Batal", null).show()
    }
    val bar = LinearLayout(this)
    fun button(label: String, run: () -> Unit) = bar.addView(Button(this).apply { text = label; setOnClickListener { run() } },
        LinearLayout.LayoutParams(0, -2, 1f))
    fun jump(to: Long) { offset = to.coerceIn(0, maxOf(file.length() - 1, 0)); load() }
    button("<") { jump(offset - 256) }
    button(">") { if (offset + 256 < file.length()) jump(offset + 256) }
    button("Ke") { input("Offset hex, mis. 1A0") { jump(it.removePrefix("0x").toLong(16)) } }
    if (writable) button("Ubah") {
        input("offset: byte, mis. 1A0: DE AD") { line ->
            val at = line.substringBefore(':').trim().removePrefix("0x").toLong(16)
            val bytes = line.substringAfter(':').trim().split(Regex("\\s+")).map { it.toInt(16).also { v -> require(v in 0..255) }.toByte() }
            require(line.contains(':') && at >= 0 && at + bytes.size <= file.length())
            RandomAccessFile(file, "rw").use { it.seek(at); it.write(bytes.toByteArray()) }
            jump(at / 256 * 256)
        }
    }
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    box.addView(bar)
    box.addView(ScrollView(this).apply { addView(view) })
    load()
    AlertDialog.Builder(this).setTitle(file.name).setView(box).setPositiveButton("Tutup", null).show()
}
