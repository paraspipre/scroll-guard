package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Full-screen card shown over the feed. Only one is visible at a time. */
class Overlay(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    private var pill: TextView? = null
    private var hintUntil = 0L

    /** A small label at the top of the screen. It never blocks touches. */
    fun label(text: String) {
        if (SystemClock.elapsedRealtime() >= hintUntil) draw(text)
    }

    /** Like [label], but stays for a moment before anything can replace it. */
    fun hint(text: String, millis: Long) {
        hintUntil = SystemClock.elapsedRealtime() + millis
        draw(text)
        handler.postDelayed({ if (pill?.text?.toString() == text) removePill() }, millis)
    }

    /** Removes the counter when leaving a feed, but lets a hint finish. */
    fun clearLabel() {
        if (SystemClock.elapsedRealtime() >= hintUntil) removePill()
    }

    private var bar: View? = null

    /** A bar at the top with buttons. The rest of the screen stays usable, so the person can watch or take over. */
    fun banner(text: String, buttons: List<Pair<String, () -> Unit>>) {
        val pad = Ui.dp(service, 12)
        val wide = buttons.size > 2 || text.length > 70
        val row = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            background = Ui.shape(service, Ui.CARD, 22)
            setPadding(pad * 3 / 2, pad, pad, pad)
            addView(Ui.text(service, text, 15f, bold = true).apply { maxLines = 8 }, if (wide) Ui.full(service) else Ui.share(service))
            val place = if (wide) LinearLayout(service).also { it.gravity = Gravity.END; addView(it, Ui.full(service, 10)) } else this
            buttons.forEach { (label, action) ->
                place.addView(Ui.button(service, label, primary = true, action).apply { minWidth = Ui.dp(service, 72); addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (Trace.on) { val at = IntArray(2); v.getLocationOnScreen(at); Trace.log("button [$label] ${at[0] + v.width / 2} ${at[1] + v.height / 2}") } } },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = pad })
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP; horizontalMargin = 0.02f; y = Ui.dp(service, 8) }
        removePill()
        // The new bar goes up before the old one leaves, so Stop is never missing.
        val old = bar
        runCatching { windows.addView(row, params); bar = row }
        old?.let { runCatching { windows.removeView(it) } }
    }

    /**
     * A small card at the side that can be dragged away. For moments when the person needs the whole screen,
     * because a bar at the top would cover the search field of most apps.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun handle(text: String, buttons: List<Pair<String, () -> Unit>>) {
        val screen = service.resources.displayMetrics
        val pad = Ui.dp(service, 10)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = place?.first ?: pad; y = place?.second ?: (screen.heightPixels * 0.62f).toInt() }
        val card = Ui.column(service).apply {
            background = Ui.shape(service, Ui.CARD, 20)
            setPadding(pad, pad, pad, pad)
            addView(Ui.text(service, "\u2630  $text", 13f, bold = true).apply { maxLines = 5; maxWidth = Ui.dp(service, 210); setPadding(pad / 2, pad / 2, pad / 2, pad); contentDescription = "$text. Drag to move." })
            val row = LinearLayout(service).also { addView(it) }
            buttons.forEachIndexed { i, (label, action) ->
                row.addView(Ui.button(service, label, primary = i == 0, action).apply { minWidth = Ui.dp(service, 56); addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { if (Trace.on) { val at = IntArray(2); v.getLocationOnScreen(at); Trace.log("button [$label] ${at[0] + v.width / 2} ${at[1] + v.height / 2}") } } } },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = if (i == 0) 0 else pad })
            }
        }
        var fromX = 0f; var fromY = 0f; var x0 = 0; var y0 = 0
        card.getChildAt(0).setOnTouchListener { _, e ->
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> { fromX = e.rawX; fromY = e.rawY; x0 = params.x; y0 = params.y }
                android.view.MotionEvent.ACTION_MOVE -> {
                    // Counted from the right edge, so dragging to the left makes x larger.
                    params.x = (x0 - (e.rawX - fromX).toInt()).coerceIn(0, (screen.widthPixels - card.width).coerceAtLeast(0))
                    params.y = (y0 + (e.rawY - fromY).toInt()).coerceIn(0, (screen.heightPixels - card.height).coerceAtLeast(0))
                    place = params.x to params.y
                    runCatching { windows.updateViewLayout(card, params) }
                }
            }
            true
        }
        removePill()
        val old = bar
        runCatching { windows.addView(card, params); bar = card }
        old?.let { runCatching { windows.removeView(it) } }
    }

    /** Where the person dragged the small card to. */
    private var place: Pair<Int, Int>? = null

    fun clearBanner() { bar?.let { runCatching { windows.removeView(it) } }; bar = null }

    private var cover: View? = null
    private val uncover = Runnable { cover?.let { runCatching { windows.removeView(it) } }; cover = null }

    /** Hides the whole screen for a moment while the feed moves on underneath. Touches and swipes pass through. */
    fun cover(text: String, millis: Long) {
        handler.removeCallbacks(uncover)
        handler.postDelayed(uncover, millis)
        if (cover != null) return
        removePill()
        Trace.log("cover [$text]")
        val pad = Ui.dp(service, 28)
        val page = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Ui.BACKGROUND)
            addView(Ui.text(service, text, 34f, bold = true), Ui.full(service))
            addView(Ui.text(service, "Moving on.", 18f, Ui.MUTED), Ui.full(service, 12))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        runCatching { windows.addView(page, params) }.onSuccess { cover = page }
    }

    private fun draw(text: String) {
        if (pill?.text?.toString() != text) Trace.log("label [$text]")
        pill?.let { it.text = text; return }
        val label = Ui.text(service, text, 14f, Ui.ACCENT, bold = true).apply {
            background = Ui.shape(service, Ui.BACKGROUND, 20)
            setPadding(Ui.dp(service, 16), Ui.dp(service, 8), Ui.dp(service, 16), Ui.dp(service, 8))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = Ui.dp(service, 56)
        }
        runCatching { windows.addView(label, params) }.onSuccess { pill = label }
    }

    private fun removePill() {
        pill?.let { runCatching { windows.removeView(it) } }
        pill = null
        hintUntil = 0L
    }

    /** Clears everything, for when the app is closed. */
    fun hideAll() {
        hide()
        removePill()
        handler.removeCallbacks(uncover)
        uncover.run()
    }

    val showing: Boolean get() = view != null

    fun show(title: String, body: String, buttons: List<Pair<String, () -> Unit>>, highlight: Boolean = true) {
        hide()
        removePill()
        val pad = Ui.dp(service, 28)
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
            setBackgroundColor(Ui.BACKGROUND)
            isClickable = true
            addView(Ui.text(service, title, 34f, bold = true), Ui.full(service))
            if (body.isNotEmpty()) addView(Ui.text(service, body, 18f, Ui.MUTED), Ui.full(service, 12))
        }
        buttons.forEachIndexed { i, (text, action) ->
            card.addView(Ui.button(service, text, primary = highlight && i == 0) { hide(); action() },
                Ui.full(service, if (i == 0) 28 else 10))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        runCatching { windows.addView(card, params) }.onSuccess {
            view = card
            Trace.log("card [$title]")
            if (Trace.on) card.post {
                for (i in 0 until card.childCount) {
                    val child = card.getChildAt(i)
                    if (!child.isClickable) continue
                    val at = IntArray(2).also { child.getLocationOnScreen(it) }
                    Trace.log("button [${(child as TextView).text}] ${at[0] + child.width / 2} ${at[1] + child.height / 2}")
                }
            }
        }
    }

    /** A short pause that closes by itself. */
    fun pause(title: String, seconds: Int) {
        show(title, "Next one in $seconds s", emptyList())
        val mine = view
        handler.postDelayed({ if (view === mine) hide() }, seconds * 1000L)
    }

    fun hide() {
        view?.let { runCatching { windows.removeView(it) } }
        view = null
    }
}
