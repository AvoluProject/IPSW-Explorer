package com.forreal.ipsw

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Palette for native dialogs that follow the active Compose design system. */
class Palette(context: Context, settings: ExplorerSettings = ExplorerSettings()) {
    val dark = when (settings.themeMode) {
        "light" -> false
        "dark" -> true
        else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }
    private val fluent = settings.designSystem == "fluent"
    val bg = Color.parseColor(
        when {
            fluent && dark -> "#202020"
            fluent -> "#F3F3F3"
            dark -> "#121318"
            else -> "#F7F7FA"
        }
    )
    val card = Color.parseColor(
        when {
            fluent && dark -> "#292929"
            fluent -> "#FFFFFF"
            dark -> "#24262D"
            else -> "#FFFFFF"
        }
    )
    val text = if (dark) Color.WHITE else Color.BLACK
    val sub = Color.parseColor(if (dark) "#BFC5D2" else "#5D6470")
    val cornerRadius = if (fluent) 6 else 16
    val blue = Color.parseColor(
        when {
            fluent && dark && settings.accent == "blue" -> "#60CDFF"
            fluent && settings.accent == "blue" -> "#0078D4"
            dark && settings.accent == "purple" -> "#D0BCFF"
            dark && settings.accent == "green" -> "#A4D18B"
            dark && settings.accent == "orange" -> "#FFB96F"
            dark && settings.accent == "pink" -> "#FFB0D2"
            dark && settings.accent == "teal" -> "#80D5D2"
            dark -> "#A8C7FA"
            settings.accent == "purple" -> "#6750A4"
            settings.accent == "green" -> "#386A20"
            settings.accent == "orange" -> "#8D4E00"
            settings.accent == "pink" -> "#9A4070"
            settings.accent == "teal" -> "#006A6A"
            else -> "#315EA8"
        }
    )
}

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.round(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

/** Plain action list. No blur, backdrop sampling, or translucent glass. */
fun Context.sheet(palette: Palette, title: String, actions: List<Pair<String, () -> Unit>>) {
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(palette.card, palette.cornerRadius)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    val heading = TextView(this).apply {
        text = title
        textSize = 13f
        setTextColor(palette.sub)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    content.addView(heading)

    actions.forEach { (label, action) ->
        val row = TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(if (label.startsWith("Hapus")) Color.RED else palette.text)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                dialog.dismiss()
                action()
            }
        }
        content.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    dialog.setContentView(ScrollView(this).apply { addView(content) })
    dialog.show()
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        setGravity(Gravity.BOTTOM)
        setLayout(-1, -2)
        attributes = attributes.also {
            it.width = WindowManager.LayoutParams.MATCH_PARENT
            it.height = WindowManager.LayoutParams.WRAP_CONTENT
        }
    }
}
