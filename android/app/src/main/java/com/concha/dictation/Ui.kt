package com.concha.dictation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sin

/**
 * The shared look of the app (dark, rounded cards, orange main button, green "on"), so every screen
 * matches the saved mockups in design/. Plain Android views, no libraries.
 */
object Ui {
    val bg = Color.parseColor("#14141A")
    val card = Color.parseColor("#1B1B22")
    val border = Color.parseColor("#2B2B34")
    val field = Color.parseColor("#14141A")
    val chip = Color.parseColor("#2A2A33")
    val orange = Color.parseColor("#E8571A")
    val green = Color.parseColor("#2E9E4F")
    val red = Color.parseColor("#D64545")
    val muted = Color.parseColor("#9A9AA3")
    val white = Color.WHITE

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    /** A rounded rectangle, optionally with a thin outline. */
    fun shape(c: Context, fill: Int, radiusDp: Int, stroke: Int? = null, strokeDp: Int = 1) =
        GradientDrawable().apply {
            setColor(fill); cornerRadius = dp(c, radiusDp).toFloat()
            if (stroke != null) setStroke(dp(c, strokeDp), stroke)
        }

    /** A vertical card with a soft border. Add your own views to it. */
    fun card(c: Context, fill: Int = card, stroke: Int = border): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(c, fill, 20, stroke)
        setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(c, 14)) }
    }

    fun title(c: Context, text: String, sp: Float = 20f) = TextView(c).apply {
        this.text = text; textSize = sp; setTextColor(white); setTypeface(null, Typeface.BOLD)
    }

    fun body(c: Context, text: String, sp: Float = 14f, color: Int = muted) = TextView(c).apply {
        this.text = text; textSize = sp; setTextColor(color)
    }

    fun chip(c: Context, text: String) = TextView(c).apply {
        this.text = text; textSize = 13f; setTextColor(Color.parseColor("#B5B5BE"))
        background = shape(c, chip, 12)
        setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(c, 8), 0) }
    }

    /** A small tinted icon from res/drawable. */
    fun icon(c: Context, res: Int, tint: Int = white, sizeDp: Int = 24) = ImageView(c).apply {
        setImageResource(res); setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
    }

    /** Big orange main button, optionally with an icon on the left. */
    fun primaryButton(c: Context, text: String, iconRes: Int? = null) = Button(c).apply {
        this.text = text; textSize = 18f; isAllCaps = false; setTextColor(white)
        setTypeface(null, Typeface.BOLD)
        background = shape(c, orange, 16)
        stateListAnimator = null
        minHeight = dp(c, 54); minimumHeight = dp(c, 54)
        if (iconRes != null) {
            val d = c.getDrawable(iconRes)!!.mutate().apply { setTint(white); setBounds(0, 0, dp(c, 22), dp(c, 22)) }
            setCompoundDrawables(d, null, null, null); compoundDrawablePadding = dp(c, 10)
            setPadding(dp(c, 40), 0, dp(c, 40), 0)
        }
    }

    /** Quiet outlined button (Copy results, small actions). */
    fun outlineButton(c: Context, text: String, sp: Float = 15f) = Button(c).apply {
        this.text = text; textSize = sp; isAllCaps = false; setTextColor(white)
        background = shape(c, Color.TRANSPARENT, 22, Color.parseColor("#44444F"))
        stateListAnimator = null
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10))
    }

    /** The on/off switch: green when on. */
    fun switch(c: Context, checked: Boolean) = Switch(c).apply {
        isChecked = checked
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        trackTintList = ColorStateList(states, intArrayOf(green, Color.parseColor("#3A3A44")))
        thumbTintList = ColorStateList(states, intArrayOf(white, Color.parseColor("#C8C8D0")))
    }

    /** A row: [title on the left ... view on the right]. */
    fun row(c: Context, left: View, right: View?) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) addView(right)
    }
}

/** The little sound-wave bars on the main screen. Grey when idle, green while listening. */
class WaveformView(context: Context) : View(context) {
    var active = false
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        paint.color = if (active) Ui.green else Color.parseColor("#4A4A55")
        val bar = Ui.dp(context, 3).toFloat()
        val gap = Ui.dp(context, 4).toFloat()
        val count = (width / (bar + gap)).toInt()
        for (i in 0 until count) {
            // A fixed, pleasant-looking pattern (not real audio): tall in the middle of each wave.
            val h = (0.25f + 0.75f * abs(sin(i * 0.55f) * sin(i * 0.17f + 1f))) * height
            val x = i * (bar + gap)
            val rect = RectF(x, (height - h) / 2, x + bar, (height + h) / 2)
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint)
        }
    }
}
