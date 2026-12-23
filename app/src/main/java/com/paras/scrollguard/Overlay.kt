package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout

/** Full-screen card shown over the feed. Only one is visible at a time. */
class Overlay(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    val showing: Boolean get() = view != null

    fun show(title: String, body: String, buttons: List<Pair<String, () -> Unit>>, highlight: Boolean = true) {
        hide()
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
        runCatching { windows.addView(card, params) }.onSuccess { view = card }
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
