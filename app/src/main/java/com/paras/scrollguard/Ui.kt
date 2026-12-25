package com.paras.scrollguard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The look of the whole app in one place. */
object Ui {
    val BACKGROUND = Color.rgb(24, 20, 33)
    val CARD = Color.rgb(37, 31, 51)
    val RAISED = Color.rgb(55, 47, 75)
    val TEXT = Color.rgb(247, 243, 252)
    val MUTED = Color.rgb(184, 174, 204)
    val ACCENT = Color.rgb(255, 170, 133)
    val LEARN = Color.rgb(137, 207, 255)
    val USEFUL = Color.rgb(196, 170, 255)
    val ALERT = Color.rgb(255, 122, 150)

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun shape(context: Context, color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
    }

    fun pressable(context: Context, color: Int, radius: Int): Drawable = RippleDrawable(
        ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), shape(context, color, radius), null
    )

    fun text(context: Context, value: String, size: Float = 16f, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setLineSpacing(0f, 1.12f)
        }

    fun button(context: Context, label: String, primary: Boolean = false, action: () -> Unit): TextView =
        text(context, label, 16f, if (primary) BACKGROUND else TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(context, 50)
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            background = pressable(context, if (primary) ACCENT else RAISED, 16)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
            setOnClickListener { action() }
        }

    @Suppress("UseSwitchCompatOrMaterialCode")
    fun switch(context: Context, on: Boolean, changed: (Boolean) -> Unit): android.widget.Switch = android.widget.Switch(context).apply {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        textSize = 16f
        setTextColor(TEXT)
        minHeight = dp(context, 52)
        switchPadding = dp(context, 16)
        thumbTintList = ColorStateList(states, intArrayOf(ACCENT, MUTED))
        trackTintList = ColorStateList(states, intArrayOf(Color.rgb(124, 84, 78), RAISED))
        isChecked = on
        setOnCheckedChangeListener { _, checked -> changed(checked) }
    }

    fun column(context: Context): LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun full(context: Context, top: Int = 0): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(context, top) }

    /** Equal-width share of a row. */
    fun share(context: Context, start: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(context, start) }
}

/** One rounded bar split into coloured parts. The empty part is what is left before the limit. */
class Strip(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val area = RectF()
    private var parts: List<Pair<Int, Int>> = emptyList()
    private var whole = 1

    fun set(newParts: List<Pair<Int, Int>>, limit: Int) {
        parts = newParts
        whole = maxOf(limit, newParts.sumOf { it.first }, 1)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        clip.reset()
        clip.addRoundRect(area, height / 2f, height / 2f, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        paint.color = Ui.RAISED
        canvas.drawRect(area, paint)
        var x = 0f
        parts.forEach { (amount, color) ->
            val next = x + width * amount / whole.toFloat()
            paint.color = color
            canvas.drawRect(x, 0f, next, height.toFloat(), paint)
            x = next
        }
        canvas.restore()
    }
}
