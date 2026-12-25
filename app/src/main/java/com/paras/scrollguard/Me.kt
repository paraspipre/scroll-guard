package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the person told Pixie about themselves. It stays on this phone and is the only source for answers in forms. */
object Me {
    private const val FACTS = "about_me"
    private const val ANSWERS = "about_answers"
    const val ALONE = "send_alone"

    fun facts(context: Context) = Prefs(context).sp.getString(FACTS, "").orEmpty()
    fun setFacts(context: Context, text: String) = Prefs(context).sp.edit().putString(FACTS, text.trim().take(4000)).apply()

    fun answers(context: Context): Map<String, String> = runCatching {
        JSONObject(Prefs(context).sp.getString(ANSWERS, "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
    }.getOrDefault(emptyMap())

    fun remember(context: Context, question: String, answer: String) {
        val o = JSONObject(answers(context)).put(question.trim().take(200), answer.trim().take(500))
        Prefs(context).sp.edit().putString(ANSWERS, o.toString()).apply()
    }
    fun forget(context: Context, question: String) { val o = JSONObject(answers(context)); o.remove(question); Prefs(context).sp.edit().putString(ANSWERS, o.toString()).apply() }

    /** The same question asked again gets the same answer, without any guessing. */
    fun known(context: Context, question: String): String? = Hands.squash(question).let { q -> answers(context).entries.firstOrNull { Hands.squash(it.key) == q }?.value }

    fun everything(context: Context): String = facts(context) + answers(context).entries.joinToString("") { "\n${it.key.trimEnd('?', ':')}: ${it.value}" }.take(2000)

    fun years(facts: String): Int? = Regex("total experience\\D{0,12}(\\d+)", RegexOption.IGNORE_CASE).find(facts)?.groupValues?.get(1)?.toIntOrNull()
    fun limit(facts: String): Int? = Regex("(?:at most|max(?:imum)?|up to) (\\d+) years", RegexOption.IGNORE_CASE).find(facts)?.groupValues?.get(1)?.toIntOrNull()

    /** Leaves out empty lines, and an "experience" that gives dates instead of years. Then lists what the person should add. */
    fun tidy(facts: String): String {
        val years = Regex("\\d+(\\.\\d+)? ?\\+? ?(years?|yrs?|months?)", RegexOption.IGNORE_CASE)
        val lines = facts.lines().map { it.trim() }.filter { it.isNotEmpty() && it.substringAfter(':', "x").isNotBlank() && !(it.startsWith("Total experience", true) && !years.containsMatchIn(it)) }
        return (lines + listOf("Total experience", "Notice period", "Looking for").filter { l -> lines.none { it.startsWith(l, true) } }.map { "$it: " }).joinToString("\n")
    }

    /** The model talks about the person by name. On their own phone that sounds odd. */
    fun toYou(text: String, facts: String): String {
        val full = Regex("(?m)^name:\\s*(.+)$", RegexOption.IGNORE_CASE).find(facts)?.groupValues?.get(1)?.trim() ?: return text
        val name = "(?:${Regex.escape(full)}|${Regex.escape(full.substringBefore(' '))}|the (?:person|candidate|applicant))"
        var s = text.replace(Regex("\\b$name['’]s\\b", RegexOption.IGNORE_CASE), "your")
        listOf("has" to "have", "is" to "are", "does" to "do", "was" to "were", "lacks" to "lack", "wants" to "want", "needs" to "need", "meets" to "meet").forEach { (a, b) -> s = s.replace(Regex("\\b$name $a\\b", RegexOption.IGNORE_CASE), "you $b") }
        return s.replace(Regex("\\b$name\\b", RegexOption.IGNORE_CASE), "you").replaceFirstChar { it.uppercase() }
    }

    /** Whether Pixie may press send or submit by itself. Off until the person switches it on. */
    fun alone(context: Context) = Prefs(context).sp.getBoolean(ALONE, false)
}

/** Rules that hold for every answer in a form, whatever the model says. */
object Honest {
    /** Questions that want a few sentences. A draft for a salary or a date would only be made up. */
    fun isStory(question: String) = question.length > 20 && Regex("\\b(why|describe|tell us|tell me|explain|what (makes|interests|motivates|do you know)|how (would|do|did|have) you|cover letter|about yourself|summary|share|strengths?|achievements?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(question) && !personal(question)

    private val private = Regex("\\b(gender|sex|disab\\w*|religio\\w*|caste|category|race|ethnic\\w*|veteran|marital|pregnan\\w*|convict\\w*|criminal|salary|ctc|lpa|compensation|date of birth|dob|age|aadhaar|pan (?:card|number)|passport)\\b")
    private val promise = Regex("\\b(i agree|agree to|consent|certify|declare|confirm that|acknowledge|terms|privacy policy)\\b")

    /** Questions that only the person may answer, unless they already did. */
    fun personal(question: String) = private.containsMatchIn(Hands.squash(question))
    fun isPromise(question: String) = promise.containsMatchIn(Hands.squash(question))

    /** "Python 3 years" in the facts answers "How many years of experience do you have with Python?" exactly. */
    fun yearsOf(question: String, facts: String): String? {
        val q = " ${Hands.squash(question)} "
        if (!Regex("\\byears?\\b").containsMatchIn(q)) return null
        if (Regex("(total|overall|professional|work) (years? of )?(work |professional )?experience|years? of (total|overall|professional|work) experience(?! (do you have )?(with|in|using))").containsMatchIn(q) && !Regex(" (with|in|using) ").containsMatchIn(q)) return Me.years(facts)?.toString()
        return facts.split(Regex("[,;\\n:]")).mapNotNull { Regex("^\\s*([A-Za-z][\\w .+#/-]*?)\\s+(\\d+)\\s*(?:\\+\\s*)?(?:years?|yrs?)\\b").find(it) }
            .filter { " ${Hands.squash(it.groupValues[1])} " in q }.maxByOrNull { it.groupValues[1].length }?.groupValues?.get(2)
    }

    /**
     * Returns the answer if the facts carry it, otherwise null, which means: ask the person.
     * Numbers and names have to stand in the facts, so nothing invented gets through.
     */
    fun check(question: String, options: List<String>, answer: String, facts: String): String? {
        val a = answer.trim().trim('"', '.').trim()
        if (a.isEmpty() || a.equals("ask", true) || a.uppercase().startsWith("ASK")) return null
        if (isPromise(question)) return null
        val f = " ${Hands.squash(facts)} "
        if (personal(question) && Hands.squash(question).split(' ').none { it.length > 3 && private.matches(it) && " $it " in f }) {
            return options.firstOrNull { Regex("prefer not|rather not|decline").containsMatchIn(it.lowercase()) }
        }
        if (options.isNotEmpty()) {
            val s = Hands.squash(a)
            return options.firstOrNull { Hands.squash(it) == s } ?: options.filter { s.isNotEmpty() && (s in Hands.squash(it) || Hands.squash(it) in s) }.singleOrNull()
        }
        val digits = facts.filter { it.isDigit() || it == '.' || it == '\n' || it == ',' }
        if (Regex("how many|years?|number|days").containsMatchIn(question.lowercase()) && a.none { it.isDigit() }) return null
        for (n in Regex("\\d[\\d ]*\\d|\\d").findAll(a).map { it.value.replace(" ", "") }) if (n !in digits.replace(" ", "") && !Regex("(?<!\\d)$n(?!\\d)").containsMatchIn(facts)) return null
        // "How many years with Tableau" must not borrow the number of another skill.
        if (Regex("\\byears?\\b").containsMatchIn(question.lowercase()) && yearsOf(question, facts) == null) return null
        val words = Hands.squash(a).split(' ').filter { it.length > 3 && it.none(Char::isDigit) }
        if (words.isNotEmpty() && words.count { " $it" in f } * 2 < words.size) return null
        return a
    }
}

/** Asks the person one question in the middle of a job, and waits. */
object AskPerson {
    class Question(val text: String, val options: List<String>, val draft: (() -> String?)?) { val answer = CompletableFuture<String?>() }
    @Volatile var open: Question? = null

    /** Null means: skip this. Call it off the main thread. */
    fun ask(service: GuardService, text: String, options: List<String> = emptyList(), draft: (() -> String?)? = null): String? {
        val q = Question(text, options, draft).also { open = it }
        Trace.log("asks person [$text] options=${options.size}")
        service.startActivity(Intent(service, AskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return runCatching { q.answer.get(5, TimeUnit.MINUTES) }.getOrNull().also { open = null }
    }
}

class AskActivity : ComponentActivity() {
    private var question: AskPerson.Question? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val q = AskPerson.open ?: return finish()
        question = q
        val pad = Ui.dp(this, 24)
        fun placed(v: View, name: String) = v.apply { addOnLayoutChangeListener { it, _, _, _, _, _, _, _, _ -> if (Trace.on) { val at = IntArray(2); it.getLocationOnScreen(at); Trace.log("ask $name ${at[0] + it.width / 2} ${at[1] + it.height / 2}") } } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = Ui.dp(this@AskActivity, 320)
            background = Ui.shape(this@AskActivity, Ui.CARD, 28)
            setPadding(pad, pad, pad, pad)
            addView(Ui.text(this@AskActivity, "I don't know this one", 14f, Ui.ACCENT, bold = true), Ui.full(this@AskActivity))
            addView(Ui.text(this@AskActivity, q.text, 20f, bold = true), Ui.full(this@AskActivity, 6))
        }
        if (q.options.isNotEmpty()) q.options.take(12).forEach { o -> box.addView(placed(Ui.button(this, o) { done(o) }, "option [$o]"), Ui.full(this, 10)) }
        else {
            val field = EditText(this).apply { hint = "Your answer"; setTextColor(Ui.TEXT); setHintTextColor(Ui.MUTED); background = Ui.shape(this@AskActivity, Ui.RAISED, 14); setPadding(pad / 2, pad / 2, pad / 2, pad / 2); gravity = Gravity.TOP; minLines = if (q.draft != null) 3 else 1 }
            box.addView(placed(field, "field"), Ui.full(this, 14))
            if (q.draft != null) box.addView(Ui.button(this, "Write a draft for me") {
                field.hint = "Writing..."
                Thread { val d = runCatching { q.draft.invoke() }.getOrNull(); runOnUiThread { if (!isDestroyed) { field.setText(d.orEmpty()); field.hint = "Your answer" } } }.start()
            }, Ui.full(this, 10))
            box.addView(placed(Ui.button(this, "Use this answer", primary = true) { field.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }, "use"), Ui.full(this, 14))
        }
        box.addView(placed(Ui.button(this, "Skip") { done(null) }, "skip"), Ui.full(this, 10))
        box.addView(Ui.text(this, "I'll remember your answer on this phone. You can change it under About me.", 13f, Ui.MUTED), Ui.full(this, 12))
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun done(answer: String?) { question?.answer?.complete(answer); finish() }
    override fun onDestroy() { if (isFinishing) question?.answer?.complete(null); super.onDestroy() }
}

/** Where the person writes the facts, or lets Pixie read them from a resume. */
class AboutActivity : PageActivity() {
    private var field: EditText? = null
    private var status: TextView? = null
    private val scope = MainScope()
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> read(uri, pdf = true) } }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> read(uri, pdf = false) } }

    override fun build() {
        val kept = field?.text?.toString()
        heading("About me", "Pixie answers forms and judges jobs from these facts only. They stay on this phone.")
        card("Facts").apply {
            field = input(HINT, 12).apply { setText(kept ?: Me.facts(this@AboutActivity)) }
            addView(field, Ui.full(this@AboutActivity, 12))
            status = Ui.text(this@AboutActivity, "", 14f, Ui.ACCENT).apply { visibility = View.GONE }
            addView(status, Ui.full(this@AboutActivity, 8))
            action("Save", true) { Me.setFacts(this@AboutActivity, field?.text.toString()); say("Saved on this phone.") }
            action("Read my resume (PDF)") { pickPdf.launch(arrayOf("application/pdf")) }
            action("Read my resume (photo)") { pickPhoto.launch(arrayOf("image/*")) }
            note("Check what I read before you save. A line like \"Looking for: Data Scientist jobs in Bangalore, at most 4 years asked\" helps me judge jobs.")
        }
        card("Trust").apply {
            val alone = Me.alone(this@AboutActivity)
            note(if (alone) "Pixie sends and submits by itself." else "Pixie asks you before it sends or submits.", Ui.TEXT)
            note("Either way it asks when it doesn't know an answer, and it never pays, deletes, or agrees to terms for you.")
            action(if (alone) "Ask me before sending" else "Let Pixie send by itself") { prefs.sp.edit().putBoolean(Me.ALONE, !alone).apply(); refresh() }
        }
        val answers = Me.answers(this)
        if (answers.isNotEmpty()) card("Answers you gave me").apply {
            answers.forEach { (q, a) -> note("$q\n$a", Ui.TEXT); action("Forget this answer") { Me.forget(this@AboutActivity, q); refresh() } }
        }
    }

    private fun tell(text: String) { status?.text = text; status?.visibility = View.VISIBLE }

    /** Up to three pages of a PDF, or one photo. */
    private fun pages(uri: Uri, pdf: Boolean): List<Bitmap> {
        if (!pdf) return listOf(ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 2000) d.setTargetSize((info.size.width * 2000L / longest).toInt().coerceAtLeast(1), (info.size.height * 2000L / longest).toInt().coerceAtLeast(1))
        })
        return contentResolver.openFileDescriptor(uri, "r")!!.use { file -> PdfRenderer(file).use { doc -> (0 until minOf(3, doc.pageCount)).map { i ->
            doc.openPage(i).use { p -> Bitmap.createBitmap(1400, (1400L * p.height / p.width).toInt().coerceIn(1, 2800), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
        } } }
    }

    private fun read(uri: Uri, pdf: Boolean) {
        if (!TalkModel.ready(this)) return tell("I need my talking model to read files. You can get it on the first page.")
        tell("Reading. This can take a minute...")
        scope.launch {
            val pages = withContext(Dispatchers.IO) { runCatching { pages(uri, pdf) }.getOrDefault(emptyList()) }
            val read = pages.mapIndexed { i, p -> if (pages.size > 1) tell("Reading page ${i + 1} of ${pages.size}..."); Eyes.text(this@AboutActivity, p).also { p.recycle() } }
            if (isDestroyed) return@launch
            val text = read.filterNotNull().joinToString("\n")
            if (pages.isNotEmpty() && read.all { it == null }) return@launch tell("My model is resting right now. Try again in a moment.")
            if (text.length < 40) return@launch tell("I couldn't read that file.")
            Trace.log("resume read ${text.length} letters")
            tell("Turning it into facts...")
            val (facts, problem) = Talker.shared(this@AboutActivity).sense(Config.resumeSystem, text.take(5000), null, null) {}
            if (isDestroyed) return@launch
            if (problem != null || facts.isEmpty()) return@launch tell(problem ?: "I couldn't turn it into facts.")
            field?.setText(Me.tidy(facts))
            tell("Please check every line, add what's missing, then tap Save.")
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val HINT = "Name: \nEmail: \nPhone: \nCity: \nCurrent role: \nTotal experience: 2 years\nSkills: Python 3 years, SQL 2 years\nEducation: \nNotice period: \nRelocation: \nLooking for: "
    }
}
