package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.widget.EditText

/** One job that was shown: what was understood, what can change, and a button to do it. Everything here can be corrected. */
class JobActivity : PageActivity() {
    private val name get() = intent.getStringExtra("name").orEmpty()
    private var wish: EditText? = null
    private var typed = ""
    private var rules: EditText? = null
    @Volatile private var thinking = false
    private var tried = false
    private var opened = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { if (live || Runs.live?.name == name) refresh(); handler.postDelayed(this, 1500) } }
    private var live = false

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
    override fun onResume() { super.onResume(); handler.postDelayed(tick, 1500) }
    override fun onPause() { handler.removeCallbacks(tick); keep(); super.onPause() }

    private fun keep() {
        typed = wish?.text?.toString() ?: typed
        val now = rules?.text?.toString()?.trim() ?: return
        Routines.get(this, name)?.let { if (it.rules != now) Routines.save(this, it.with(rules = now)) }
    }

    override fun build() {
        keep()
        wish = null; rules = null
        val job = Routines.get(this, name) ?: return finish()
        val app = job.steps.firstOrNull { it.app.isNotEmpty() }?.app.orEmpty()
        val title = runCatching { packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } }.getOrDefault("")
        heading(job.name, if (job.goal.isEmpty()) "${job.steps.size} steps${if (title.isEmpty()) "" else " in $title"}." else "What I understood: ${job.goal}.")
        if (job.marks == null && TalkActivity.ready(this)) learn(job, title)
        val plan = JobPlan(job, title)

        val now = Runs.live?.takeIf { it.name == job.name }
        live = now != null
        if (now != null) card("Working on it").apply {
            note(now.text().ifEmpty { "Opening the app" }, Ui.TEXT)
            action("Stop") { GuardService.current?.halt() }
        }
        if (thinking) card("One moment").note("I'm working out what you showed me. You can already use it.", Ui.ACCENT)
        card("Do it").apply {
            val example = plan.choices.firstOrNull()?.let { if (it.kind == "text") "something else" else "another ${it.kind}" }
            note(if (example == null) "Just like you showed it." else "Leave it empty to do it like you showed it.")
            wish = input(if (example == null) "Anything special this time" else "For example: with $example").apply { setText(typed) }
            addView(wish, Ui.full(context, 12))
            action("Do it now", true) {
                val said = wish?.text.toString().trim()
                typed = ""; wish?.setText("")
                GuardService.current?.repeatRoutine(job, said) ?: say("Turn on the guard first.")
            }
            note("Or say: \"Hey ${Config.assistantName}, do ${job.name}${if (example == null) "" else " with $example"}\".")
        }
        val runs = Runs.all(this).filter { it.name == job.name }.takeLast(4).reversed()
        if (runs.isNotEmpty()) card("Last times").apply {
            runs.forEach { r ->
                val at = android.text.format.DateUtils.getRelativeTimeSpanString(r.at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
                link("$at: ${r.changes.ifEmpty { "as you showed it" }}", (if (r.ok) "It worked." else r.why.ifEmpty { "It was stopped." }) + if (r.log.isEmpty()) "" else if (opened == r.at) " Tap to close." else " Tap to see each step.") { opened = if (opened == r.at) 0L else r.at; refresh() }
                if (opened == r.at && r.log.isNotEmpty()) {
                    addView(Ui.text(context, r.text(), 13f, Ui.MUTED).apply { setTextIsSelectable(true) }, Ui.full(context, 6))
                    action("Share these steps") { open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${job.name}, ${r.changes.ifEmpty { "as shown" }}\n${r.text()}"), "Share the steps")) }
                }
            }
            action("Do the last one again") { val r = runs.first(); GuardService.current?.perform { replay(job, like = r.values) } ?: say("Turn on the guard first.") }
        }
        card("What you can change").apply {
            if (plan.choices.isEmpty()) note("Nothing yet. Tap a step below if it should be different sometimes.")
            plan.choices.forEach { note("${it.kind}: ${it.value}", Ui.TEXT) }
        }
        card("Steps").apply {
            note("Tap a step to change how I treat it.")
            job.steps.forEachIndexed { i, s ->
                val mark = plan.marks[i]
                val names = if (s.also.isEmpty()) "" else ". Also called ${s.also.joinToString(", ")}"
                val how = when { s.ai != null -> "I think here by myself"; s.typed != null -> "You can say other words"; mark != null -> "Can change (${mark.kind})"; plan.kindOf(i) != null -> "Goes with the ${plan.kindOf(i)}"; else -> "Always this button$names" }
                link("${i + 1}. ${s.line()}", how) {
                    if (s.ai != null || s.typed != null) return@link
                    val marks = plan.marks.toMutableMap()
                    if (mark != null) marks.remove(i) else marks[i] = Mark("option", s.title.ifEmpty { return@link })
                    Routines.save(context, job.with(marks = marks))
                    refresh()
                }
            }
        }
        card("Small questions on the way").apply {
            note("Apps sometimes ask something in between, such as a size. Tell me what you usually want.")
            rules = input("For example: always the regular size, no extras", 2).apply { setText(job.rules) }
            addView(rules, Ui.full(context, 12))
        }
        card(null).apply {
            action("Show it again") { GuardService.current?.teach(job.name) ?: say("Turn on the guard first.") }
            action("Forget this job") { rules = null; Routines.forget(context, job.name); say("Forgotten."); finish() }
        }
    }

    /** Runs once after a job was shown, in the background. */
    private fun learn(job: Routine, app: String) {
        if (tried) return
        tried = true
        thinking = true
        val talker = Talker.shared(this)
        val context = applicationContext
        Thread {
            val brain = Brain { skill, question, most -> kotlinx.coroutines.runBlocking { talker.quick(skill.system, question, most, skill.shots) } }
            val learned = runCatching { Learner.learn(job, app, brain) }.getOrDefault(job)
            // The person may have changed or forgotten it in the meantime.
            if (learned.marks != null && Routines.get(context, job.name)?.marks == null && Routines.get(context, job.name) != null) Routines.save(context, learned)
            runOnUiThread { thinking = false; if (!isDestroyed) refresh() }
        }.start()
    }

    companion object {
        fun open(context: Context, name: String) = Intent(context, JobActivity::class.java).putExtra("name", name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
