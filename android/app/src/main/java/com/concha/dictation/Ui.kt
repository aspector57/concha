package com.concha.dictation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.ViewGroup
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

    /** Big orange main button, with an optional icon centered next to the text. */
    fun primaryButton(c: Context, text: String, iconRes: Int? = null) = PrimaryButton(c, text, iconRes)

    /** Quiet outlined button (Copy results, small actions). */
    fun outlineButton(c: Context, text: String, sp: Float = 15f) = Button(c).apply {
        this.text = text; textSize = sp; isAllCaps = false; setTextColor(white)
        background = shape(c, Color.TRANSPARENT, 22, Color.parseColor("#44444F"))
        stateListAnimator = null
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10))
    }

    /** The on/off switch: bright green when on, drawn here so Samsung's own style cannot dim it. */
    fun switch(c: Context, checked: Boolean) = Switch(c).apply {
        val w = dp(c, 52); val h = dp(c, 30)
        fun track(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = h / 2f; setSize(w, h) }
        trackDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), track(Color.parseColor("#34C759")))
            addState(intArrayOf(), track(Color.parseColor("#3A3A44")))
        }
        thumbDrawable = InsetDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(Color.WHITE); setSize(dp(c, 24), dp(c, 24))
        }, dp(c, 3))
        showText = false
        isChecked = checked
    }

    /** A row: [title on the left ... view on the right]. */
    fun row(c: Context, left: View, right: View?) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) addView(right)
    }
}

/** The orange main button. A LinearLayout so the icon and the words sit together in the middle. */
class PrimaryButton(c: Context, label: String, iconRes: Int?) : LinearLayout(c) {
    private val labelView = TextView(c)
    var text: CharSequence
        get() = labelView.text
        set(v) { labelView.text = v }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER
        background = Ui.shape(c, Ui.orange, 16)
        foreground = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#44FFFFFF")), null,
            Ui.shape(c, Color.WHITE, 16))
        minimumHeight = Ui.dp(c, 54)
        isClickable = true; isFocusable = true
        if (iconRes != null) addView(Ui.icon(c, iconRes, Color.WHITE, 22).apply {
            (layoutParams as LayoutParams).rightMargin = Ui.dp(c, 10)
        })
        labelView.apply { text = label; textSize = 18f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD) }
        addView(labelView)
    }
}

/** Chips that wrap onto new lines when the row is full (used for "My words"). */
class FlowLayout(context: Context, private val gap: Int) : ViewGroup(context) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val maxW = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            v.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + v.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), y + rowH + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            if (x > 0 && x + v.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
            v.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + v.measuredWidth, paddingTop + y + v.measuredHeight)
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
    }
}

/**
 * The sound-wave bars on the main screen. Still and grey when idle. While [active] they turn green and
 * move, taller when you speak louder ([level] gives how loud you are right now, 0 to about 0.3).
 */
class WaveformView(context: Context) : View(context) {
    var active = false
        set(value) { field = value; smooth = 0f; invalidate() }
    var level: () -> Double = { 0.0 }
    private var smooth = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        paint.color = if (active) Color.parseColor("#34C759") else Color.parseColor("#4A4A55")
        val bar = Ui.dp(context, 3).toFloat()
        val gap = Ui.dp(context, 4).toFloat()
        val count = (width / (bar + gap)).toInt()
        val phase = if (active) (System.nanoTime() / 1_000_000_000.0 * 5.0).toFloat() else 0f
        // Follow the real voice loudness, smoothed so the bars glide instead of jumping.
        val target = if (active) (level().toFloat() * 7f).coerceIn(0.12f, 1f) else 1f
        smooth += (target - smooth) * 0.25f
        for (i in 0 until count) {
            val shape = abs(sin(i * 0.55f - phase) * sin(i * 0.17f + 1f - phase * 0.6f))
            val h = (0.15f + 0.85f * shape) * height * smooth
            val x = i * (bar + gap)
            canvas.drawRoundRect(RectF(x, (height - h) / 2, x + bar, (height + h) / 2), bar / 2, bar / 2, paint)
        }
        if (active) postInvalidateOnAnimation()
    }
}
