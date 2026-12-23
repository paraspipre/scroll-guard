package com.paras.scrollguard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Shows the team at work: the plan, who is busy, the page being read, and what came out. */
class MissionActivity : PageActivity() {
    private var box: EditText? = null
    private var typed = ""
    private var speech: TextToSpeech? = null
    private var speak = false
    private var spoken: Mission? = null
    private val draw = Runnable { if (!isFinishing) refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speech = TextToSpeech(this) { }
        if (savedInstanceState == null) begin(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); begin(intent) }

    private fun begin(intent: Intent) {
        val said = intent.getStringExtra("said") ?: return
        intent.removeExtra("said")
        speak = intent.getBooleanExtra("aloud", false)
        askToNotify()
        Crew.start(this, said)
    }

    /** The answer can only arrive in another app if notifications are allowed. */
    private fun askToNotify() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !prefs.sp.getBoolean("asked_notify", false)) {
            prefs.sp.edit().putBoolean("asked_notify", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onResume() { super.onResume(); Crew.changed = { page.removeCallbacks(draw); page.postDelayed(draw, 120) } }
    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }
    override fun onPause() { typed = box?.text?.toString() ?: typed; super.onPause() }
    override fun onDestroy() { if (isFinishing) Crew.changed = null; letGo(); speech?.shutdown(); super.onDestroy() }

    /** The web page belongs to the team, so this page only borrows it. */
    private fun letGo() { Crew.web?.view?.let { (it.parent as? ViewGroup)?.removeView(it) } }

    override fun build() {
        letGo()
        typed = box?.text?.toString() ?: typed
        heading("Missions", "Say what you want done. A team of agents plans it, does it and checks it, all on this phone.")
        val m = Crew.now
        val busy = m != null && m.stage != Stage.DONE && m.stage != Stage.STOPPED
        if (m != null) mission(m, busy)
        if (!busy) ask()
        val old = MissionLog.all(this).reversed().filter { it.first != m?.said }
        if (!busy && old.isNotEmpty()) {
            card("Earlier").apply { old.take(5).forEach { note(it.first, Ui.TEXT); if (it.second.isNotEmpty()) note(it.second.take(400)) }; action("Clear this list") { MissionLog.clear(this@MissionActivity); refresh() } }
        }
    }

    private fun ask() = card(if (Crew.now == null) "New mission" else "Another one").run {
        box = input("For example: compare prices of Sony WH-CH520 and send the best one to Rahul", 3).apply { setText(typed) }
        addView(box, Ui.full(this@MissionActivity, 12))
        action("Start", true) { val said = box?.text.toString(); if (said.isBlank()) say("Write what you want done first.") else launch(said) }
        if (Crew.now == null) listOf("What did I miss?", "Research the best time to visit Coorg", "Compare prices of Sony WH-CH520").forEach { s -> action(s) { launch(s) } }
        note("Research and prices use the internet: the search engine and the shops see what you look for, as in a browser. The thinking stays on this phone.")
        if (!People.allowed(this@MissionActivity)) action("Allow contacts, to send answers") { requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 1) }
    }

    private fun launch(said: String) {
        if (!TalkModel.ready(this)) return say("I need the talking model for this. Get it on Today.")
        typed = ""; box?.setText(""); speak = false
        askToNotify()
        Crew.start(this, said)
    }

    private fun mission(m: Mission, busy: Boolean) {
        card(m.said.take(140)).apply {
            when (m.stage) {
                Stage.PLANNING -> note("Lead: making a plan", Ui.ACCENT)
                Stage.ASKING -> note("Lead: this is my plan. Shall I go?", Ui.ACCENT)
                Stage.WORKING -> note(if (m.steps.any { it.duty.role.needsGuard }) "The team is working. You can watch." else "The team is working. You can use other apps. I'll tell you when it's done.", Ui.ACCENT)
                else -> note(m.end, if (m.steps.isNotEmpty() && m.steps.all { it.state == Progress.State.DONE }) Ui.USEFUL else Ui.MUTED)
            }
            m.steps.forEachIndexed { i, p ->
                addView(Ui.text(this@MissionActivity, "${i + 1}. ${p.duty.line()}", 16f, bold = true), Ui.full(this@MissionActivity, 14))
                val color = when (p.state) { Progress.State.DONE -> Ui.USEFUL; Progress.State.WORKING -> Ui.ACCENT; else -> Ui.MUTED }
                note("${p.duty.role.title}: ${p.note.ifEmpty { p.state.word }}", color)
            }
            if (m.stage == Stage.ASKING) action("Go", true) { Crew.go() }
            if (busy) action(if (m.stage == Stage.ASKING) "Cancel" else "Stop") { Crew.stop() }
            if (busy) post { for (i in 0 until childCount) (getChildAt(i) as? android.widget.TextView)?.takeIf { it.isClickable }?.let { b -> val at = IntArray(2).also(b::getLocationOnScreen); Trace.log("mission button [${b.text}] ${at[0] + b.width / 2} ${at[1] + b.height / 2}") } }
        }
        Crew.web?.view?.let(::preview)
        m.steps.forEach { p ->
            val f = p.finding ?: return@forEach
            if (f.full.isEmpty()) return@forEach
            card(if (f.ok) p.duty.role.title else "${p.duty.role.title} couldn't do it").apply {
                addView(Ui.text(this@MissionActivity, f.full, 16f).apply { setTextIsSelectable(true) }, Ui.full(this@MissionActivity, 8))
                f.links.forEachIndexed { i, l -> action(if (p.duty.role == Role.RESEARCHER) "[${i + 1}] ${l.site}" else l.title) { open(Intent(Intent.ACTION_VIEW, Uri.parse(l.address))) } }
                if (p.duty.role == Role.RESEARCHER && f.ok) action("Read it aloud") { aloud(f.short) }
            }
        }
        if (m.stage == Stage.DONE && speak && spoken !== m) { spoken = m; m.steps.mapNotNull { it.finding?.short }.joinToString(" ").ifEmpty { m.end }.let(::aloud) }
    }

    private fun aloud(text: String) { speech?.speak(text.take(900), TextToSpeech.QUEUE_FLUSH, null, "mission") }

    /** What the Researcher or Shopper has open right now. Touching it does nothing, so nobody presses something by accident. */
    private fun preview(view: WebView) {
        val frame = object : FrameLayout(this) { override fun onInterceptTouchEvent(e: android.view.MotionEvent) = true }
        frame.clipToOutline = true
        frame.background = Ui.shape(this, Ui.CARD, 24)
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, resources.displayMetrics.heightPixels))
        page.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260)).apply { topMargin = dp(16) })
    }

    companion object {
        @Volatile var visible = false

        fun open(context: Context, said: String) = Intent(context, MissionActivity::class.java).putExtra("said", said).putExtra("aloud", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
