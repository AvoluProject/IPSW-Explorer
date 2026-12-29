package com.forreal.ipsw

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.*
import android.widget.*

class Palette(c: Context) {
    val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val bg = Color.parseColor(if (dark) "#000000" else "#F2F2F7")
    val card = Color.parseColor(if (dark) "#1C1C1E" else "#FFFFFF")
    val glass = Color.parseColor(if (dark) "#B3161618" else "#B3F9F9FB")
    val text = if (dark) Color.WHITE else Color.BLACK
    val sub = Color.parseColor("#8E8E93")
    val blue = Color.parseColor(if (dark) "#0A84FF" else "#007AFF")
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun Context.round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

/** Frosted bar: blurs the content behind it on Android 12+, translucent below that. */
class Glass(c: Context, private val source: View, private val p: Palette) : LinearLayout(c) {
    private val node by lazy { RenderNode("glass") }
    init { orientation = VERTICAL; setWillNotDraw(false) }
    override fun onDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
            node.setPosition(0, 0, width, height)
            node.setRenderEffect(RenderEffect.createBlurEffect(60f, 60f, Shader.TileMode.CLAMP))
            val r = node.beginRecording()
            r.drawColor(p.bg)
            r.translate((source.left - left).toFloat(), (source.top - top).toFloat())
            source.draw(r)
            node.endRecording()
            canvas.drawRenderNode(node)
        }
        canvas.drawColor(p.glass)
    }
}

/** iOS-style action sheet with blurred backdrop. */
fun Context.sheet(p: Palette, title: String, actions: List<Pair<String, () -> Unit>>) {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(p.card, 22) }
    fun row(label: String, color: Int, run: () -> Unit) = box.addView(TextView(this).apply {
        text = label; textSize = 17f; setTextColor(color); gravity = Gravity.CENTER
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnClickListener { d.dismiss(); run() }
    })
    row(title, p.sub) {}
    actions.forEach { row(it.first, if (it.first.startsWith("Hapus")) Color.RED else p.blue, it.second) }
    d.setContentView(ScrollView(this).apply { addView(box) })
    d.window!!.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        setGravity(Gravity.BOTTOM)
        if (Build.VERSION.SDK_INT >= 31) {
            addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            attributes = attributes.also { it.blurBehindRadius = 50 }
        }
    }
    d.show()
    d.window!!.setLayout(-1, -2)
}
