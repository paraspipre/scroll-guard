package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** One question on a form. */
class Field(val kind: Kind, val question: String, val options: List<String>, val filled: String) {
    enum class Kind { TEXT, CHOICE, TICK, LIST }
    fun line(n: Int) = "$n $question" + if (options.isEmpty()) "" else " Options: ${options.joinToString(", ")}"
}

/** What came of one job post. The answers are kept, so the person can see what was said in their name. */
class Applied(val title: String, val state: String, val why: String, val answers: List<Pair<String, String>>, val day: String) {
    fun json(): JSONObject = JSONObject().put("title", title).put("state", state).put("why", why).put("day", day).put("answers", JSONArray().apply { answers.forEach { put(JSONArray().put(it.first).put(it.second)) } })
    companion object {
        const val SENT = "Applied"; const val SKIPPED = "Skipped"; const val YOURS = "Needs you"
        private const val KEY = "applications"
        fun all(context: Context): List<Applied> = runCatching { JSONArray(Prefs(context).sp.getString(KEY, "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Applied(o.getString("title"), o.getString("state"), o.optString("why"), o.getJSONArray("answers").let { l -> (0 until l.length()).map { l.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } }, o.optString("day")) } } } }.getOrDefault(emptyList())
        fun add(context: Context, one: Applied) = Prefs(context).sp.edit().putString(KEY, JSONArray().apply { (all(context) + one).takeLast(200).forEach { put(it.json()) } }.toString()).apply()
        fun clear(context: Context) = Prefs(context).sp.edit().remove(KEY).apply()
    }
}

/** Reads a screen, judges it, answers its questions and writes, always from the person's own facts. */
class Worker(private val service: GuardService, val hands: Hands, private val talker: Talker) {
    private val given = ArrayList<Pair<String, String>>()
    private fun think(system: String, question: String, most: Int) = runBlocking { talker.quick(system, question, most) }

    class Verdict(val fits: Boolean, val why: String)

    /** The model judges, while plain code compares the years, because small models are bad at numbers. */
    fun judge(text: String): Verdict? {
        val facts = Me.everything(service)
        val answer = think(Config.judgeSystem + facts, text.take(3500) + checked(text, facts), 90) ?: return null
        Trace.log("judged [${answer.replace("\n", " | ")}]")
        val fit = Regex("FIT:\\s*(yes|no)", RegexOption.IGNORE_CASE).find(answer)?.groupValues?.get(1)?.lowercase() ?: return null
        return Verdict(fit == "yes" && !tooMuch(text, facts), Me.toYou(Regex("WHY:\\s*(.+)", RegexOption.IGNORE_CASE).find(answer)?.groupValues?.get(1)?.trim().orEmpty(), facts))
    }

    /** Fills every question it can on this page. False if the person chose to skip. */
    fun fill(): Boolean {
        val seen = HashSet<String>()
        repeat(6) {
            if (hands.stopped) return false
            val form = hands.form() ?: return true
            val open = form.fields.withIndex().filter { (_, f) -> f.filled.isEmpty() && f.question !in seen }
            if (open.isNotEmpty() && !answer(form, open.map { it.index }, seen)) return false
            // Only go on down while there is something new to see.
            val before = hands.form()?.fields?.map { it.question }.orEmpty()
            if (!hands.canScroll()) return true
            hands.scroll(true, 1)
            val after = hands.form()?.fields?.map { it.question }.orEmpty()
            if (after == before || after.all { it in seen || it in before }) return true
        }
        return true
    }

    private fun answer(form: Hands.Form, open: List<Int>, seen: HashSet<String>): Boolean {
        val facts = Me.everything(service)
        val found = HashMap<Int, String>()
        // Known answers and exact numbers first. The model gets only the rest.
        for (i in open) form.fields[i].let { f -> (Me.known(service, f.question) ?: Honest.yearsOf(f.question, facts).takeIf { f.options.isEmpty() })?.let { a -> found[i] = if (f.options.isEmpty()) a else f.options.firstOrNull { Hands.squash(it) == Hands.squash(a) } ?: return@let } }
        val rest = open.filter { it !in found && form.fields[it].kind != Field.Kind.TICK && form.fields[it].kind != Field.Kind.LIST }
        if (rest.isNotEmpty()) {
            service.banner("Reading ${rest.size} question${if (rest.size == 1) "" else "s"}")
            val said = think(Config.formSystem + facts, rest.withIndex().joinToString("\n") { form.fields[it.value].line(it.index + 1) }, 40 + rest.size * 24).orEmpty()
            val lines = Regex("(?m)^\\s*(\\d+)\\s*[:.)]\\s*(.+)$").findAll(said).associate { it.groupValues[1].toInt() to it.groupValues[2] }
            rest.forEachIndexed { n, i -> form.fields[i].let { f -> lines[n + 1]?.let { Honest.check(f.question, f.options, it, facts) }?.let { found[i] = it } } }
            Trace.log("form ${rest.size} asked, ${rest.count { it in found }} known")
        }
        for (i in open) {
            if (hands.stopped) return false
            val f = form.fields[i]
            seen += f.question
            var a = found[i]
            if (f.kind == Field.Kind.LIST) {
                // The choices of a list only show once it is open.
                val options = hands.openList(form, i)
                if (options.isEmpty()) continue
                a = Me.known(service, f.question) ?: think(Config.formSystem + facts, "1 ${f.question} Options: ${options.joinToString(", ")}", 40)?.let { Regex("1\\s*[:.)]\\s*(.+)").find(it)?.groupValues?.get(1) }?.let { Honest.check(f.question, options, it, facts) }
                val pick = a ?: asked(f.question, options, null) ?: return false
                if (!hands.pickFromList(pick)) return true
                given += f.question to pick
                continue
            }
            if (a == null) {
                a = asked(if (f.kind == Field.Kind.TICK) "Should I tick this? ${f.question}" else f.question, if (f.kind == Field.Kind.TICK) listOf("Yes", "No") else f.options, if (f.options.isEmpty() && Honest.isStory(f.question)) f.question else null) ?: return false
                if (f.kind != Field.Kind.TICK && !Honest.isPromise(f.question)) Me.remember(service, f.question, a)
                hands.rest(700)
            }
            service.banner("${f.question.take(40)}: ${a.take(30)}")
            if (!hands.enter(form, i, a)) hands.say("I couldn't fill \"${f.question.take(30)}\".") else { given += f.question to a; Trace.log("filled [${f.question.take(50)}]") }
            hands.rest(350)
        }
        return true
    }

    private fun asked(question: String, options: List<String>, draftFor: String?): String? {
        service.banner(null)
        return AskPerson.ask(service, question, options, draftFor?.let { q -> { think(Config.draftSystem + Me.everything(service), q, 160) } })
    }

    fun takeGiven(): List<Pair<String, String>> = given.toList().also { given.clear() }

    /** Writes a reply to the chat on screen and sends it, or leaves it in the box if the person says no. */
    fun reply(wish: String) {
        val chat = hands.conversation()
        if (chat.isEmpty()) return hands.say("I can't read a chat here.")
        service.banner("Reading the chat")
        val text = think(Config.replySystem, chat + if (wish.isEmpty()) "" else "\nWish: $wish", 120)?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }
        service.banner(null)
        if (hands.stopped) return
        if (text == null) return hands.say("I couldn't think of a reply.")
        Trace.log("reply written [$text]")
        if (!hands.write(text)) return hands.say("I couldn't find the message box.")
        hands.rest(500)
        if (!Me.alone(service) && !service.confirm("Send this? \"${text.take(120)}\"", "Send")) return hands.say("It's in the box. Change it as you like.")
        hands.pressNamed(Regex("send( message)?"), "send").let { hands.say(if (it) "Sent." else "I couldn't press send. Tap it yourself.") }
    }

    /** Judges what is on screen and says why. */
    fun tellVerdict() {
        if (Me.facts(service).isBlank()) return needFacts()
        service.banner("Reading the page")
        val text = hands.readPage()
        val v = judge(text)
        service.banner(null)
        if (hands.stopped) return
        if (v == null) return hands.say("I couldn't judge this.")
        service.notice((if (v.fits) "Yes, this fits you. " else "I'd skip this. ") + v.why)
    }

    fun needFacts() {
        service.startActivity(Intent(service, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        hands.say("Tell me about yourself first.")
    }

    // ---- Applying for jobs ----

    fun applyToThis() {
        if (Me.facts(service).isBlank()) return needFacts()
        val title = hands.pageText().lines().firstOrNull { it.split(' ').size in 2..14 && it.length > 8 } ?: "This job"
        val one = applyHere(title, Me.alone(service))
        Applied.add(service, one)
        service.banner(null)
        if (!hands.stopped) service.notice("${one.state}. ${one.why}")
    }

    /** Searches, reads each post, applies to the ones that fit, and keeps a record of all of them. */
    fun applyFor(role: String, place: String, site: Config.JobSite, count: Int, alone: Boolean) {
        if (Me.facts(service).isBlank()) return needFacts()
        val today = LocalDate.now().toString()
        val left = DAY_LIMIT - Applied.all(service).count { it.day == today && it.state == Applied.SENT }
        if (left <= 0) return hands.say("That's $DAY_LIMIT applications today. Let's go on tomorrow.")
        service.banner("Searching $role")
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(site.link(role, place))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (service.packageManager.getLaunchIntentForPackage(site.app) != null) open.setPackage(site.app)
        runCatching { service.startActivity(open) }.onFailure { return hands.say("I couldn't open ${site.name}.") }
        hands.rest(4000)
        val visited = HashSet<String>()
        var sent = 0
        var seen = 0
        var dry = 0
        while (sent < minOf(count, left) && seen < count * 6 && dry < 4 && !hands.stopped) {
            val screen = hands.screen()
            val card = screen?.items?.withIndex()?.firstOrNull { (_, item) -> isPost(item, role) && Hands.squash(item.label) !in visited }
            if (screen == null || card == null) { hands.scroll(true, 1); dry++; continue }
            dry = 0; seen++
            val title = card.value.label
            visited += Hands.squash(title)
            service.banner("Reading: ${title.take(50)}")
            if (!hands.pressItem(screen, card.index)) continue
            hands.rest(2000)
            val one = applyHere(title, alone)
            Trace.log("job [${one.title.take(60)}] ${one.state}: ${one.why}")
            Applied.add(service, one)
            if (one.state == Applied.SENT) sent++
            if (hands.stopped) break
            // Back to the list, however deep the form was.
            for (i in 0 until 4) { if (hands.screen()?.items?.any { isPost(it, role) && Hands.squash(it.label) in visited || Hands.squash(it.label) == Hands.squash(title) } == true) break; hands.back(); hands.rest(1300); hands.pressNamed(Regex("save|save draft|save application|leave|exit"), null); hands.rest(500) }
        }
        service.banner(null)
        if (!hands.stopped) hands.say(if (seen == 0) "I found no job posts here." else "Read $seen jobs, applied to $sent.")
        service.startActivity(Intent(service, AppliedActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun isPost(item: Item, role: String): Boolean {
        val words = Hands.squash(item.label).split(' ')
        if (item.box || item.on != null || words.size < 4) return false
        return Hands.squash(role).split(' ').any { it.length > 1 && it in words } || Regex("\\b(engineer|developer|analyst|scientist|manager|executive|designer|intern|associate|consultant|architect|specialist|lead)\\b").containsMatchIn(Hands.squash(item.label))
    }

    /** Works on the job post that is open now. */
    fun applyHere(title: String, alone: Boolean): Applied {
        takeGiven()
        fun out(state: String, why: String) = Applied(title.take(120), state, why, takeGiven(), LocalDate.now().toString())
        val text = hands.readPage()
        if (hands.stopped) return out(Applied.YOURS, "You stopped me.")
        if (Regex("\\b(applied \\d|you applied|application submitted|already applied)\\b").containsMatchIn(text.lowercase())) return out(Applied.SKIPPED, "You already applied.")
        val v = judge(text) ?: return out(Applied.YOURS, "I couldn't judge this one.")
        if (!v.fits) { service.banner("Skipping. ${v.why}"); hands.rest(1500); return out(Applied.SKIPPED, v.why) }
        service.banner("Fits. ${v.why}")
        hands.rest(1200)
        val app = hands.screen()?.app
        if (!hands.pressNamed(APPLY, null)) return out(Applied.YOURS, "It fits, but I found no apply button.")
        hands.rest(2200)
        if (hands.screen()?.app != app) return out(Applied.YOURS, "It fits, but you apply on the company's own website.")
        return form(alone).let { (state, why) -> out(state, why.ifEmpty { v.why }) }
    }

    private fun form(alone: Boolean): Pair<String, String> {
        var last = ""
        var same = 0
        repeat(14) {
            if (hands.stopped) return Applied.YOURS to "You stopped me."
            if (DONE.containsMatchIn(hands.pageText().lowercase())) { hands.pressNamed(Regex("done|not now|dismiss|close|got it"), null); return Applied.SENT to "" }
            if (!fill()) return Applied.YOURS to if (hands.stopped) "You stopped me." else "You skipped a question."
            val page = hands.pageText()
            same = if (page == last) same + 1 else 0
            if (same >= 2) return Applied.YOURS to "The form didn't go on. Something on it needs you."
            last = page
            // A bare "Apply" ends a form only if there was a form.
            val end = if (hands.hasNamed(SUBMIT)) SUBMIT else APPLY.takeIf { given.isNotEmpty() && hands.hasNamed(it) }
            if (end != null) {
                if (!alone && !service.confirm("All filled in. Submit this application?", "Submit")) return Applied.YOURS to "Filled in, not submitted."
                service.banner("Submitting")
                hands.pressNamed(end, null)
            } else if (!hands.pressNamed(NEXT, null)) { if (!hands.canScroll()) return Applied.YOURS to "I found no button to go on."; hands.scroll(true, 1) }
            hands.rest(1800)
        }
        return Applied.YOURS to "That form was too long for me."
    }

    companion object {
        const val DAY_LIMIT = 15
        val APPLY = Regex("easy apply|quick apply|apply|apply now|apply here|i am interested|easy apply to .*|apply to .*")
        val SUBMIT = Regex("submit|submit application|send application|submit my application|confirm and apply")
        val NEXT = Regex("next|continue|review|review application|review your application|save and continue|save continue|save and next|proceed|continue to next step|review your application")
        val DONE = Regex("application (was |has been )?(sent|submitted|received)|successfully applied|applied successfully|thanks for applying|thank you for applying")

        /** "2 to 4 years" gives 2, "10+ years" gives 10. */
        fun yearsAsked(text: String): Int? = (Regex("(\\d{1,2})\\s*(?:to|-|\u2013)\\s*\\d{1,2}\\s*\\+?\\s*(?:years|yrs)", RegexOption.IGNORE_CASE).find(text) ?: Regex("(\\d{1,2})\\s*\\+?\\s*(?:years|yrs)", RegexOption.IGNORE_CASE).find(text))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 40 }
        fun tooMuch(text: String, facts: String): Boolean { val asked = yearsAsked(text) ?: return false; val has = Me.years(facts) ?: return false; return asked > (Me.limit(facts) ?: (has + 2)) || asked > has + 2 }
        fun checked(text: String, facts: String): String {
            val asked = yearsAsked(text) ?: return ""
            val has = Me.years(facts) ?: return ""
            return "\nChecked: the job asks for at least $asked years and the person has $has. " + if (tooMuch(text, facts)) "That is too much." else "That is fine."
        }
    }
}

/** The record of what Pixie did in the person's name. */
class AppliedActivity : PageActivity() {
    override fun build() {
        val all = Applied.all(this).reversed()
        heading("Applications", if (all.isEmpty()) "Nothing yet. Say: apply for data scientist jobs in Bangalore on LinkedIn." else "${all.count { it.state == Applied.SENT }} applied, ${all.count { it.state == Applied.YOURS }} need you, ${all.count { it.state == Applied.SKIPPED }} skipped.")
        all.take(60).forEach { one ->
            card(one.title.take(90)).apply {
                note("${one.state}, ${one.day}", if (one.state == Applied.SENT) Ui.USEFUL else if (one.state == Applied.YOURS) Ui.ACCENT else Ui.MUTED)
                if (one.why.isNotEmpty()) note(one.why)
                if (one.answers.isNotEmpty()) note(one.answers.joinToString("\n") { "${it.first}: ${it.second}" }, Ui.TEXT)
            }
        }
        if (all.isNotEmpty()) card(null).action("Clear this list") { Applied.clear(this); refresh() }
    }
}
