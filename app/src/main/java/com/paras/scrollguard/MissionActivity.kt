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

/** Jobs: say what you want, or show it once. While a team works, it shows the plan, who is busy, the page being read, and what came out. */
class MissionActivity : PageActivity() {
    private var box: EditText? = null
    private var typed = ""
    private var nameBox: EditText? = null
    private var newName = ""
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
        if (!Features.on(this, Feature.JOBS)) return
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
    override fun onPause() { keep(); super.onPause() }
    private fun keep() { typed = box?.text?.toString() ?: typed; newName = nameBox?.text?.toString() ?: newName }
    override fun onDestroy() { if (isFinishing) Crew.changed = null; letGo(); speech?.shutdown(); super.onDestroy() }

    /** The web page belongs to the team, so this page only borrows it. */
    private fun letGo() { Crew.web?.view?.let { (it.parent as? ViewGroup)?.removeView(it) } }

    override fun build() {
        letGo()
        keep()
        box = null; nameBox = null
        if (!group(Feature.JOBS, "Say what you want, or show it once. A team of agents on this phone plans it, does it and checks it.")) return
        val m = Crew.now
        val busy = m != null && m.stage != Stage.DONE && m.stage != Stage.STOPPED
        if (m != null) mission(m, busy)
        if (busy) return
        val jobs = Routines.all(this)
        ask(jobs)
        if (jobs.isNotEmpty()) card("Jobs you taught me").apply {
            jobs.forEach { r ->
                val can = JobPlan(r, "").choices.joinToString(", ") { it.kind }
                link(r.name, "${r.steps.size} steps" + if (can.isEmpty()) "" else ". You can change: $can") { open(JobActivity.open(this@MissionActivity, r.name)) }
            }
        }
        teach()
        card("When a job has questions").apply {
            note("I fill in forms, judge pages, reply and apply for jobs from what you told me about yourself. If I don't know something, I ask you.")
            action(if (Me.facts(this@MissionActivity).isBlank()) "Tell me about you" else "About me") { open(Intent(this@MissionActivity, AboutActivity::class.java)) }
            action("Applications") { open(Intent(this@MissionActivity, AppliedActivity::class.java)) }
        }
        val old = MissionLog.all(this).reversed().filter { it.first != m?.said }
        if (old.isNotEmpty()) card("Earlier").apply { old.take(5).forEach { note(it.first, Ui.TEXT); if (it.second.isNotEmpty()) note(it.second.take(400)) }; action("Clear this list") { MissionLog.clear(this@MissionActivity); refresh() } }
    }

    private fun ask(jobs: List<Routine>) = card(if (Crew.now == null) "What shall I do?" else "Another one").run {
        box = input(if (jobs.isEmpty()) "For example: compare prices of Sony WH-CH520 and send the best one to Rahul" else "For example: do ${jobs.last().name}", 3).apply { setText(typed) }
        addView(box, Ui.full(this@MissionActivity, 12))
        action("Start", true) { val said = box?.text.toString(); if (said.isBlank()) say("Write what you want done first.") else launch(said) }
        if (Crew.now == null && jobs.isEmpty()) listOf("What did I miss?", "Research the best time to visit Coorg", "Compare prices of Sony WH-CH520").forEach { s -> action(s) { launch(s) } }
        note("Research and prices use the internet: the search engine and the shops see what you look for, as in a browser. The thinking stays on this phone.")
        if (!People.allowed(this@MissionActivity)) action("Allow contacts, to send answers") { requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 1) }
    }

    /** Shows a job by doing it. */
    private fun teach() = card("Teach me a job").run {
        note("Give it a name, tap Start showing, and do the job yourself once. A small card stays on screen, and you can drag it away. I work out what you wanted, so next time I can do it with other words and on screens that look different.")
        if (GuardService.current == null) { note("Turn on the guard first. It lets me see what you tap.", Ui.ACCENT); return@run }
        nameBox = input("Name, for example: dinner order").apply { setText(newName) }
        addView(nameBox, Ui.full(this@MissionActivity, 12))
        action("Start showing", true) {
            val n = nameBox?.text.toString().trim()
            if (n.length < 3) say("Give it a name first.") else { nameBox?.setText(""); GuardService.current?.teach(n) ?: say("Turn on the guard first.") }
        }
        note("I leave out passwords, payment apps, and buttons that pay or delete. Some apps don't report their buttons, so this won't work everywhere.")
    }

    private fun launch(said: String) {
        val known = if (Plans.more.containsMatchIn(said)) null else Routines.asked(said, Routines.all(this))
        if (known != null) { typed = ""; box?.setText(""); GuardService.current?.repeatRoutine(known.routine, known.wish, known.times) ?: say("Turn on the guard first."); return }
        if (!TalkModel.ready(this)) return say("I need the talking model for this. Get it on the first page.")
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
