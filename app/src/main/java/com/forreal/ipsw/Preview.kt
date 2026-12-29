package com.forreal.ipsw

import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.*
import android.widget.*
import java.io.*
import java.nio.ByteBuffer
import java.util.zip.*
import kotlin.concurrent.thread

private val images = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "ico")
private val media = setOf("mp4", "m4v", "mov", "3gp", "webm", "mkv", "mp3", "m4a", "m4r", "aac", "wav", "ogg", "flac", "amr")

/** Returns false when the type has no preview, so the caller falls back to text/hex. */
fun Activity.preview(file: File): Boolean {
    if (special(file)) return true
    val ext = file.extension.lowercase()
    if (ext !in images && ext !in media && ext != "pdf") return false
    val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    val box = FrameLayout(this)
    d.setContentView(box)
    fun fail() { d.dismiss(); Toast.makeText(this, "Format tidak didukung / Unsupported", Toast.LENGTH_LONG).show() }
    val center = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
    d.show()
    try {
        when {
            ext in images -> thread {
                val bmp = runCatching { decode(file) }.getOrNull()
                runOnUiThread {
                    if (bmp == null) fail() else box.addView(zoomable(ImageView(this).apply { setImageBitmap(bmp) }), center)
                }
            }
            ext in media -> {
                val v = VideoView(this)
                box.addView(v, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                val c = MediaController(this)
                c.setAnchorView(box)
                v.setMediaController(c)
                v.setOnErrorListener { _, _, _ -> fail(); true }
                v.setOnPreparedListener { v.start(); c.show(0) }
                v.setVideoPath(file.path)
                d.setOnDismissListener { v.stopPlayback() }
            }
            else -> {
                val pdf = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
                val list = ListView(this)
                list.adapter = object : BaseAdapter() {
                    override fun getCount() = pdf.pageCount
                    override fun getItem(i: Int) = i
                    override fun getItemId(i: Int) = i.toLong()
                    override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                        val page = pdf.openPage(i)
                        val w = resources.displayMetrics.widthPixels
                        val bmp = Bitmap.createBitmap(w, w * page.height / page.width, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        return ImageView(this@preview).apply { adjustViewBounds = true; setImageBitmap(bmp) }
                    }
                }
                box.addView(list, center)
                d.setOnDismissListener { list.adapter = null; pdf.close() }
            }
        }
    } catch (e: Exception) { fail() }
    return true
}

private fun decode(file: File): Bitmap? {
    check(file.length() < 40_000_000)
    var data = file.readBytes()
    val apple = data.size > 16 && String(data, 12, 4) == "CgBI"
    if (apple) data = fixCgBI(data)
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, o)
    o.inSampleSize = 1
    while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 3000) o.inSampleSize *= 2
    o.inJustDecodeBounds = false
    val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: return null
    if (!apple) return bmp
    // CgBI stores pixels as BGRA: swap red and blue back.
    val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
    val swap = floatArrayOf(0f,0f,1f,0f,0f, 0f,1f,0f,0f,0f, 1f,0f,0f,0f,0f, 0f,0f,0f,1f,0f)
    Canvas(out).drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(swap) })
    return out
}

/** Apple's PNG variant: extra CgBI chunk and IDAT without the zlib header. */
private fun fixCgBI(src: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    val idat = ByteArrayOutputStream()
    out.write(src, 0, 8)
    fun chunk(type: String, body: ByteArray) {
        val name = type.toByteArray()
        val crc = CRC32().apply { update(name); update(body) }
        out.write(ByteBuffer.allocate(4).putInt(body.size).array())
        out.write(name); out.write(body)
        out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
    }
    var i = 8
    while (i + 12 <= src.size) {
        val len = ByteBuffer.wrap(src, i, 4).int
        check(len >= 0 && len <= src.size - i - 12)
        val type = String(src, i + 4, 4)
        val body = src.copyOfRange(i + 8, i + 8 + len)
        if (type == "IDAT") idat.write(body)
        else if (type == "IEND") {
            val raw = InflaterInputStream(idat.toByteArray().inputStream(), Inflater(true))
            val packed = ByteArrayOutputStream()
            DeflaterOutputStream(packed).use { z ->
                val buf = ByteArray(65536); var total = 0
                while (true) { val n = raw.read(buf); if (n < 0) break; total += n; check(total < 100_000_000); z.write(buf, 0, n) }
            }
            chunk("IDAT", packed.toByteArray()); chunk("IEND", body)
        } else if (type != "CgBI") chunk(type, body)
        i += 12 + len
    }
    return out.toByteArray()
}

/** Pinch to zoom, drag to pan, double tap to reset. */
private fun Activity.zoomable(v: View): View {
    val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(s: ScaleGestureDetector): Boolean {
            v.scaleX = (v.scaleX * s.scaleFactor).coerceIn(1f, 10f); v.scaleY = v.scaleX
            return true
        }
    })
    val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, x: Float, y: Float): Boolean {
            v.translationX -= x; v.translationY -= y; return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            v.scaleX = 1f; v.scaleY = 1f; v.translationX = 0f; v.translationY = 0f; return true
        }
    })
    return FrameLayout(this).apply {
        addView(v, FrameLayout.LayoutParams(-1, -1))
        setOnTouchListener { _, e -> scale.onTouchEvent(e); taps.onTouchEvent(e); true }
    }
}
