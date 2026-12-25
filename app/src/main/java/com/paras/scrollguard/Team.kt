package com.paras.scrollguard

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Who does a step. Each one has its own instructions and its own tools, and all share the one model on this phone. */
enum class Role(val title: String, val word: String, val needsGuard: Boolean = false) {
    RESEARCHER("Researcher", "research"), SHOPPER("Shopper", "prices"), INBOX("Inbox", "missed", true),
    MESSENGER("Messenger", "message", true), TIMEKEEPER("Timekeeper", "remind"), OPENER("Opener", "open"), OPERATOR("Operator", "do", true),
    /** A job that the person showed once. The model doesn't know this word, so only the code gives it out. */
    TAUGHT("Your job", "taught", true),
}

/** One step of a plan. [what] is the question, product, person, time or app, and [text] is the rest. */
data class Duty(val role: Role, val what: String = "", val text: String = "") {
    fun line() = when (role) {
        Role.RESEARCHER -> "Research: $what"
        Role.SHOPPER -> "Compare prices: $what"
        Role.INBOX -> "Look through your notifications"
        Role.MESSENGER -> if (text == Plans.RESULT) "Send the answer to $what" else "Message $what: \"$text\""
        Role.TIMEKEEPER -> "Remind you at $what" + if (text.isEmpty()) "" else ": $text"
        Role.OPENER -> "Open $what"
        Role.OPERATOR -> "In $what: $text"
        Role.TAUGHT -> "Do \"$what\"" + if (text.isEmpty()) "" else " $text"
    }
    /** Steps that change something or reach other people are shown first. */
    val asks get() = role == Role.MESSENGER || role == Role.OPERATOR || role == Role.TAUGHT
}

/** Turns the model's plan into steps, and corrects the mistakes that a small model makes. */
object Plans {
    const val RESULT = "RESULT"
    /** Something else follows. */
    val more = Regex(",? (and then|then|after that) ", RegexOption.IGNORE_CASE)
    private val roles = Role.entries.filter { it != Role.TAUGHT }.associateBy { it.word }
    private val talks = Regex("\\b(message|messages|msg|send|tell|text|share|inform|ping|let|write|whats ?app|bhej\\w*|bata\\w*|bol\\w*)\\b")
    private val asksPrice = Regex("\\b(price|prices|cheap|cheaper|cheapest|cost|deal|sasta|daam)\\b")

    /** Requests with several parts, or for something that only the team can do. */
    fun isOne(said: String): Boolean {
        val s = Hands.squash(said).replace(Regex("^((hey|ok|okay) )?(${Regex.escape(Config.assistantName.lowercase())}|pixi|pixy) (ai )?"), "").replace(Regex("^(please|can you|could you) "), "")
        if (Regex("^(research|do some research|compare (the )?prices?|compare (the )?cost|find out|which (one )?is cheaper|what did i miss|what have i missed|did i miss anything|check (what i missed|my notifications)|(find|get)( me)? the (best|cheapest|lowest) price|price (check|compare))\\b").containsMatchIn(s)) return true
        if (Regex("^(turn|start|set|stop|pause|end)\\b.*\\b(focus|guard|goal)\\b").containsMatchIn(s)) return false
        if (Regex("\\b(and|then) (also )?(set a reminder|remind me)\\b").containsMatchIn(s)) return true
        return Regex("\\b(and then|then|after that|uske baad|phir) (also )?(message|text|send|tell|share|remind|research|compare|find out|open|set|turn|check)\\b").containsMatchIn(s) && !Regex("^(open|go to) (the )?(youtube|whats ?app|browser|brave|chrome)\\b").containsMatchIn(s)
    }

    fun parse(answer: String, said: String): List<Duty> {
        val words = roles.keys.joinToString("|")
        val s = Hands.squash(said)
        val steps = ArrayList<Duty>()
        // Sometimes two steps end up on one line.
        val lines = answer.lines().map { it.trim().trimStart('-', '*', ' ').replace(Regex("^\\d+[.)] "), "") }.flatMap { it.split(Regex("\\|(?=($words)\\|)")) }
        for (line in lines) {
            val part = line.split('|').map { it.trim().trim('"') }
            val role = roles[part[0].lowercase()] ?: continue
            val what = part.getOrNull(1).orEmpty().take(200)
            val text = part.drop(2).joinToString(" ").trim().take(400).let { if (it.trim('.', ' ').equals(RESULT, true)) RESULT else it }
            val known = steps.any { it.role == Role.RESEARCHER || it.role == Role.SHOPPER }
            when (role) {
                Role.RESEARCHER -> when {
                    what.isEmpty() -> Unit
                    asksPrice.containsMatchIn(Hands.squash(what)) && Regex("\\b(compare|comparison|amazon|flipkart|cheaper)\\b").containsMatchIn("$s ${Hands.squash(what)}") -> if (steps.none { it.role == Role.SHOPPER }) steps += Duty(Role.SHOPPER, product(what))
                    // After a price check, "research the best one" only repeats it.
                    steps.any { it.role == Role.SHOPPER } && !Regex("\\b(research|review|reviews|find out|look up)\\b").containsMatchIn(s) -> Unit
                    else -> steps += Duty(role, what)
                }
                Role.SHOPPER -> if (what.isNotEmpty()) steps += Duty(role, product(what))
                Role.INBOX -> steps += Duty(role)
                Role.MESSENGER -> when {
                    what.isEmpty() || Regex("me|you|us|user|myself|person").matches(Hands.squash(what)) -> Unit
                    // "Mute the chat with Office Group" is no message.
                    !talks.containsMatchIn(s.replace(Regex("\\b(in|on) whats ?app\\b"), "")) -> steps += Duty(Role.OPERATOR, "WhatsApp", said.trim())
                    // The model must not make up a person.
                    Hands.squash(what).split(' ').none { w -> w.length > 1 && s.split(' ').any { it == w || (w.length > 3 && Assistant.distance(it, w) <= 1) } } -> Unit
                    text == RESULT || text.isEmpty() -> if (known) steps += Duty(role, what, RESULT)
                    // Nobody gets words put into their mouth. A message is either the person's own words or the checked answer.
                    known && (passesOn(s, what) || !ownWords(text, s)) -> steps += Duty(role, what, RESULT)
                    ownWords(text, s) -> steps += Duty(role, what, text)
                    else -> Unit
                }
                Role.TIMEKEEPER -> time(what, s, lines.count { it.lowercase().startsWith("remind|") } == 1)?.let { steps += Duty(role, it, if (text == RESULT) "" else text) }
                Role.OPENER -> if (what.isNotEmpty()) steps += Duty(role, what)
                Role.OPERATOR -> if (what.isNotEmpty() && Hands.refuse(text) == null) steps += Duty(role, what, text.ifEmpty { said.trim() })
                Role.TAUGHT -> Unit
            }
        }
        return steps.distinct().take(6)
    }

    /** "Send the best one to Paras" passes on what was found, whatever text the model wrote for it. */
    private fun passesOn(said: String, name: String): Boolean {
        val first = Hands.squash(name).split(' ')[0]
        val part = said.split(Regex(" (?:and then|then|after that|and remind|remind) ")).lastOrNull { first in it && talks.containsMatchIn(it) } ?: return false
        val rest = part.substring(talks.findAll(part).last { first in part.substring(it.range.first) || it.range.first == 0 }.range.last + 1)
        return Regex("\\b(it|the best|the answer|the results?|the cheapest|the lowest|the summary|the price)\\b").containsMatchIn(rest)
    }

    private fun ownWords(text: String, said: String): Boolean {
        val heard = said.split(' ')
        val words = Hands.squash(text).split(' ').filter { it.length > 2 }
        return words.count { w -> heard.any { it == w || (w.length > 4 && it.take(5) == w.take(5)) } } * 10 >= words.size * 7
    }

    private fun product(what: String) = what.replace(Regex("\\b(prices?|cost|comparison|compare|of|the|cheapest|best|on|amazon|flipkart|and|or|online)\\b", RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { what }

    /** "7 in the evening" sometimes comes back as 07:00. */
    fun time(value: String, said: String, only: Boolean): String? {
        val m = Regex("(\\d{1,2})[:.](\\d{2})").find(value) ?: return null
        var hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        if (only) {
            if (hour < 12 && Regex("\\d ?pm\\b|\\b(evening|night|afternoon|shaam|raat)\\b").containsMatchIn(said) && !Regex("\\d ?am\\b|\\bmorning\\b").containsMatchIn(said)) hour += 12
            if (hour in 13..23 && Regex("\\d ?am\\b|\\bmorning\\b").containsMatchIn(said) && !Regex("\\d ?pm\\b|\\b(evening|night|afternoon)\\b").containsMatchIn(said)) hour -= 12
        }
        return if (hour in 0..23 && minute in 0..59) "%02d:%02d".format(hour, minute) else null
    }
}

/** Compares what the model wrote with what it had read. Plain rules, because a small model does not catch its own mistakes. */
object Checker {
    fun numbers(text: String): Set<String> = Regex("\\d[\\d,]*(?:\\.\\d+)?").findAll(text).map { it.value.replace(",", "").trimEnd('.').let { n -> if ('.' in n) n.trimEnd('0').trimEnd('.') else n } }.toSet()
    private val empty = Regex("\\bnothing\\b|\\b(does|do|did|is|are) ?n[o']t (\\w+ly )?(contain|provide|mention|state|answer|say|help|include|specify|available|give)|no (relevant )?information|i am sorry|i'm sorry|unable to", RegexOption.IGNORE_CASE)

    /** The facts whose figures all stand on the page. */
    fun facts(said: String, page: String): List<String> {
        val there = numbers(page)
        val words = Hands.squash(page).split(' ').toSet()
        return said.lines().map { it.trim().trimStart('*', '-', '•', ' ').replace(Regex("^\\d+[.)] "), "").replace("**", "") }.filter { it.length > 8 && !it.endsWith(':') && !empty.containsMatchIn(it) }
            .filter { line -> numbers(line).all { it in there } && Hands.squash(line).split(' ').filter { it.length > 4 }.let { w -> w.isEmpty() || w.count { it in words } * 2 >= w.size } }.distinct().take(3)
    }

    /** Leaves out sentences with figures that are in none of the notes, and references to notes that don't exist. Null if nothing is left. */
    fun answer(said: String, notes: List<String>, question: String): String? {
        val there = numbers(notes.joinToString("\n")) + numbers(question)
        val kept = said.replace("**", "").replace("\n", " ").split(Regex("(?<=[.!?\\]])\\s+(?=[A-Z])")).map { s ->
            Regex("\\[([\\d, ]+)]").replace(s) { m -> m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..notes.size }.joinToString("") { "[$it]" } }
        }.filter { s -> s.isNotBlank() && !empty.containsMatchIn(s) && numbers(s.replace(Regex("\\[\\d+]"), "")).all { it in there } }
        return kept.joinToString(" ").trim().takeIf { it.length > 8 }
    }

    /** Which of the numbered things the model chose. */
    fun chosen(said: String, count: Int): List<Int> = if (Regex("\\bnone\\b", RegexOption.IGNORE_CASE).containsMatchIn(said)) emptyList() else Regex("\\d+").findAll(said).mapNotNull { it.value.toIntOrNull() }.filter { it in 1..count }.map { it - 1 }.distinct().toList()

    /** Some notices matter whatever the model thinks. */
    fun urgent(notice: String) = Regex("missed (voice |video )?call|was this you|new sign.?in|security alert|(arriv|deliver)\\w* today|call me|asap\\b|\\burgent|are you coming|where are you|please reply|due (today|tomorrow)|out for delivery", RegexOption.IGNORE_CASE).containsMatchIn(notice)
    fun health(question: String) = Regex("\\b(safe to (take|eat)|dose|dosage|medicines?|tablets?|symptoms?|side effects?|disease|pain|fever|pregnan\\w*|supplements?|creatine|protein|blood|infection|cure|treat(ment)?|diet|weight loss|doctor)\\b", RegexOption.IGNORE_CASE).containsMatchIn(question)
    /** One-time codes are nobody's business, not even the model's. */
    fun secret(notice: String) = Regex("\\botp\\b|one.?time (password|code|pin)|verification code|\\bcvv\\b|login code|security code", RegexOption.IGNORE_CASE).containsMatchIn(notice)
}

/** What came of a step. [short] can be passed on to a person, [full] is for the screen. */
class Finding(val ok: Boolean, val short: String, val full: String = short, val links: List<Link> = emptyList())

enum class Stage { PLANNING, ASKING, WORKING, DONE, STOPPED }

class Progress(val duty: Duty) {
    enum class State(val word: String) { WAITING("Waiting"), WORKING("Working"), DONE("Done"), FAILED("Didn't work"), SKIPPED("Skipped") }
    @Volatile var state = State.WAITING
    @Volatile var note = ""
    @Volatile var finding: Finding? = null
}

class Mission(val said: String) {
    @Volatile var stage = Stage.PLANNING
    @Volatile var steps: List<Progress> = emptyList()
    @Volatile var end = ""
}

/** Past missions, on this phone only. */
object MissionLog {
    private const val KEY = "missions"
    fun all(context: Context): List<Pair<String, String>> = runCatching { JSONArray(Prefs(context).sp.getString(KEY, "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { it.getString("said") to it.getString("end") } } } }.getOrDefault(emptyList())
    fun add(context: Context, m: Mission) = Prefs(context).sp.edit().putString(KEY, JSONArray().apply { (all(context) + (m.said to m.steps.mapNotNull { it.finding?.full }.joinToString("\n"))).takeLast(20).forEach { put(JSONObject().put("said", it.first).put("end", it.second)) } }.toString()).apply()
    fun clear(context: Context) = Prefs(context).sp.edit().remove(KEY).apply()
}

/**
 * The lead of the team. It plans first, before anyone reads a web page or a notification, and the plan can't change afterwards.
 * So a text on a page can never give an order. Each step goes to one specialist, gets a second try in another way, and is then checked.
 */
object Crew {
    @Volatile var now: Mission? = null
        private set
    @Volatile var web: Web? = null
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var yes: CompletableDeferred<Boolean>? = null
    /** The page that shows the mission. Called off the main thread. */
    @Volatile var changed: (() -> Unit)? = null

    fun start(context: Context, said: String) {
        stop()
        val app = context.applicationContext
        val m = Mission(said.trim()).also { now = it }
        // Three pages at once are faster, if the phone has room for them beside the model.
        val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val tabs = List(if (memory.lowMemory || memory.totalMem < 6_500_000_000L) 1 else 3) { Web(app) }
        MissionService.start(app)
        job = scope.launch {
            try { withTimeoutOrNull(15 * 60_000L) { lead(app, m, tabs); true } ?: end(m, "This took too long, so I stopped.") } catch (e: CancellationException) { m.stage = Stage.STOPPED; throw e } catch (e: Exception) { Trace.log("mission failed ${e.javaClass.simpleName} ${e.message?.take(120)}"); end(m, "Something went wrong here. Try again.") }
            finally { web = null; changed?.invoke(); scope.launch { tabs.forEach { it.close() } }; MissionService.stop(app) }
        }
        changed?.invoke()
    }

    fun go() { yes?.complete(true) }

    fun stop() {
        val m = now ?: return
        if (m.stage == Stage.DONE || m.stage == Stage.STOPPED) return
        Trace.log("mission stopped")
        m.stage = Stage.STOPPED
        m.end = "Stopped."
        yes?.complete(false)
        job?.cancel()
        GuardService.current?.letGo()
        changed?.invoke()
    }

    /** While the team works, the feed is judged by simple rules, because both models together are too much for a phone. */
    val busy: Boolean get() = now?.stage.let { it == Stage.PLANNING || it == Stage.WORKING }

    private fun tell(context: Context) { changed?.invoke(); MissionService.show(context) }

    private fun end(m: Mission, text: String) { if (m.stage == Stage.STOPPED) return; m.end = text; m.stage = Stage.DONE; Trace.log("mission end [$text]"); changed?.invoke() }

    private suspend fun lead(context: Context, m: Mission, tabs: List<Web>) {
        if (Talker.inDanger(m.said)) return end(m, Talker.HELP)
        if (Adult.text(m.said)) return end(m, "You're not allowed to watch this.")
        val talker = Talker.shared(context)
        // A job that was shown once is known already. Only what comes after it needs a plan.
        val parts = m.said.split(Plans.more, 2)
        val taught = Routines.asked(parts[0], Routines.all(context))
        val rest = if (taught == null) m.said else parts.getOrNull(1).orEmpty()
        val plan = (if (rest.isBlank()) "" else talker.quick(Config.planSystem, rest, 150)) ?: return end(m, "My model is resting right now. Try again in a moment.")
        val steps = listOfNotNull(taught?.let { Duty(Role.TAUGHT, it.routine.name, it.wish) }) + Plans.parse(plan, rest)
        Trace.log("mission plan [${plan.replace("\n", " / ")}] -> ${steps.map { it.line() }}")
        if (steps.isEmpty()) return end(m, "I couldn't make a plan for that. Try to say it in simple steps.")
        if (steps.any { Adult.text(it.what) || Adult.text(it.text) }) return end(m, "You're not allowed to watch this.")
        m.steps = steps.map(::Progress)
        if (steps.any { it.role.needsGuard } && GuardService.current == null) return end(m, "Turn on the guard first. I need it for ${steps.first { it.role.needsGuard }.line().lowercase()}.")
        if (steps.any { it.asks } && !Me.alone(context)) {
            m.stage = Stage.ASKING
            val answer = CompletableDeferred<Boolean>().also { yes = it }
            changed?.invoke()
            if (withTimeoutOrNull(5 * 60_000L) { answer.await() } != true) return end(m, "Okay, I didn't.")
        }
        m.stage = Stage.WORKING
        val team = Team(context, talker, m, tabs) { tell(context) }
        web = tabs[0]
        for ((i, p) in m.steps.withIndex()) {
            if (!kotlin.coroutines.coroutineContext.isActive) return
            // What was found by those before, except notifications: those never go to other people.
            val known = m.steps.take(i).filter { it.duty.role == Role.RESEARCHER || it.duty.role == Role.SHOPPER }.mapNotNull { it.finding?.takeIf { f -> f.ok } }
            if (p.duty.text == Plans.RESULT && known.isEmpty()) { p.state = Progress.State.SKIPPED; p.note = "There was no answer to send."; continue }
            p.state = Progress.State.WORKING
            changed?.invoke()
            var f = team.work(p, known, 0)
            if (!f.ok && (p.duty.role == Role.RESEARCHER || p.duty.role == Role.SHOPPER)) { Trace.log("mission second try ${p.duty.line()}"); p.note = "Trying another way"; changed?.invoke(); f = team.work(p, known, 1) }
            p.finding = f
            p.state = if (f.ok) Progress.State.DONE else Progress.State.FAILED
            p.note = ""
            Trace.log("mission step ${i + 1} ${p.duty.role} ok=${f.ok} [${f.full.replace("\n", " / ")}] links=${f.links.size}")
            changed?.invoke()
        }
        MissionLog.add(context, m)
        val failed = m.steps.count { it.state != Progress.State.DONE }
        end(m, if (failed == 0) "Done." else "${m.steps.size - failed} of ${m.steps.size} steps worked.")
        // Nobody has to wait on this page. If the person is somewhere else, a notification brings the answer.
        if (MissionActivity.visible) return
        if (m.steps.none { it.duty.role.needsGuard }) return Reminders.notify(context, 30, m.end.let { e -> if (e == "Done.") "Pixie is done" else e }, m.steps.mapNotNull { it.finding?.full }.joinToString("\n").ifEmpty { m.said }.take(700), Intent(context, MissionActivity::class.java))
        runCatching { (GuardService.current ?: context).startActivity(Intent(context, MissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
    }
}

/** The specialists. */
class Team(private val context: Context, private val talker: Talker, private val mission: Mission, private val tabs: List<Web>, private val changed: () -> Unit) {

    suspend fun work(p: Progress, known: List<Finding>, attempt: Int): Finding = when (p.duty.role) {
        Role.RESEARCHER -> research(p, attempt)
        Role.SHOPPER -> shop(p, attempt)
        Role.INBOX -> inbox(p)
        Role.MESSENGER -> message(p, if (p.duty.text == Plans.RESULT) known.joinToString("\n") { it.short } else p.duty.text)
        Role.TIMEKEEPER -> remind(p.duty)
        Role.OPENER -> open(p.duty)
        Role.OPERATOR -> operate(p.duty)
        Role.TAUGHT -> {
            val job = Routines.get(context, p.duty.what)
            if (job == null) Finding(false, "I don't know this job any more.") else if (onScreen { replay(job, p.duty.text) } == true) Finding(true, "Done.") else Finding(false, "I didn't finish this job.")
        }
    }

    private fun note(p: Progress, text: String) { p.note = text; Trace.log("mission ${p.duty.role.title}: $text"); changed() }

    // ---- Researcher ----

    /** Several pages load at once, while the model reads those that are already there. */
    private suspend fun research(p: Progress, attempt: Int): Finding = coroutineScope {
        val question = p.duty.what
        val engine = Config.engines.getOrNull(attempt) ?: return@coroutineScope Finding(false, "I couldn't find an answer.")
        note(p, "Searching ${Web.site(engine)}")
        val found = tabs[0].search(question, engine)
        if (found.isEmpty()) return@coroutineScope Finding(false, "The search didn't open.")
        val pages = Channel<WebPage>(3)
        val queue = java.util.concurrent.ConcurrentLinkedQueue(found.take(8))
        val loading = launch {
            coroutineScope { tabs.forEach { tab -> launch { while (true) { val link = queue.poll() ?: break; val page = tab.read(link.address) ?: continue; if (page.text.length > 300) pages.send(page) } } } }
            pages.close()
        }
        val notes = ArrayList<String>()
        val from = ArrayList<WebPage>()
        for (page in pages) {
            note(p, "Reading ${page.site}")
            val said = talker.quick(Config.noteSystem + question, Web.passages(page.text, question), 160) ?: break
            val facts = Checker.facts(said, page.text)
            Trace.log("mission notes ${page.site} kept ${facts.size} of ${said.lines().count { it.isNotBlank() }} $facts")
            if (facts.isEmpty()) continue
            from += page
            notes += facts.joinToString(" ") { it.trimEnd('.') + "." }
            if (from.size == 3) break
        }
        loading.cancel()
        if (from.isEmpty()) return@coroutineScope Finding(false, "The pages I read didn't answer this.")
        note(p, "Putting ${from.size} pages together")
        val said = talker.quick(Config.answerSystem + question, notes.withIndex().joinToString("\n") { "${it.index + 1} ${it.value}" }, 200).orEmpty()
        val answer = Checker.answer(said, notes, question) ?: notes.withIndex().joinToString(" ") { "${it.value} [${it.index + 1}]" }
        Finding(true, answer.replace(Regex("\\s*\\[\\d+]"), "").take(600), answer + (if (from.size == 1) "\nOnly one page helped, so check this." else "") + (if (Checker.health(question)) "\nThis comes from websites. Ask a doctor or pharmacist before you act on it." else ""), from.map { Link(it.title.take(80), it.address, it.site) })
    }

    // ---- Shopper ----

    private suspend fun shop(p: Progress, attempt: Int): Finding {
        // The second time with fewer words, because shops find nothing when one word is wrong.
        val product = if (attempt == 0) p.duty.what else p.duty.what.split(' ').take(3).joinToString(" ")
        val best = ArrayList<Pair<Config.Shop, Listing>>()
        val missing = ArrayList<String>()
        note(p, "Looking at ${Config.shops.joinToString(" and ") { it.name }}")
        val opened = coroutineScope { Config.shops.mapIndexed { i, s -> async { val tab = tabs[i % tabs.size]; s to tab.alone { listings(s.address, s.card, product) } } }.awaitAll() }
        for ((shop, all) in opened) {
            if (all.isNullOrEmpty()) { missing += shop.name + if (all == null) " didn't let me in this time" else " showed nothing"; continue }
            val near = near(all, product)
            if (near.isEmpty()) { missing += "${shop.name} doesn't have it"; continue }
            val said = talker.quick(Config.shopSystem, "Product: $product\n" + near.withIndex().joinToString("\n") { "${it.index + 1} ${it.value.title.take(110)}" }).orEmpty()
            val right = Checker.chosen(said, near.size).map { near[it] }
            Trace.log("mission ${shop.name} chose ${right.size} of ${near.size} [$said]")
            cheapest(right)?.let { best += shop to it } ?: run { missing += "${shop.name} doesn't have it" }
        }
        if (best.isEmpty()) return Finding(false, "I couldn't get prices. ${missing.joinToString(", ")}.")
        val sorted = best.sortedBy { it.second.price }
        val first = sorted[0]
        val prices = sorted.joinToString("\n") { (s, l) -> "${s.name}: ₹${"%,d".format(l.price)}, ${short(l.title)}" }
        val verdict = when {
            sorted.size == 1 -> "I only got one shop. ${missing.joinToString(", ")}."
            sorted[1].second.price == first.second.price -> "Both cost the same."
            else -> "${first.first.name} is ₹${"%,d".format(sorted[1].second.price - first.second.price)} cheaper."
        }
        return Finding(true, "${p.duty.what}: ₹${"%,d".format(first.second.price)} on ${first.first.name}. $verdict", "$verdict\n$prices\nCheck seller, size and delivery before you buy.", sorted.map { (s, l) -> Link("Open on ${s.name}", l.address, s.name) })
    }

    // ---- Phone ----

    /** Runs something on the screen and waits for it. Null if the person pressed Stop. */
    private suspend fun <T : Any> onScreen(work: Hands.() -> T): T? {
        val service = GuardService.current ?: return null
        val done = CompletableDeferred<T?>()
        service.perform { try { done.complete(work().takeUnless { stopped }) } finally { done.complete(null) } }
        return done.await()
    }

    private suspend fun inbox(p: Progress): Finding {
        note(p, "Reading your notifications")
        val all = onScreen { notices() } ?: return Finding(false, "I couldn't read the notifications.")
        val open = all.filterNot(Checker::secret).take(25)
        if (open.isEmpty()) return Finding(true, "There are no notifications.")
        note(p, "Sorting ${open.size}")
        val said = talker.quick(Config.inboxSystem, open.withIndex().joinToString("\n") { "${it.index + 1} ${it.value.take(160)}" }).orEmpty()
        val chosen = Checker.chosen(said, open.size).toSet()
        val now = open.filterIndexed { i, n -> i in chosen || Checker.urgent(n) }
        val hidden = all.count(Checker::secret)
        return Finding(true, "", (if (now.isEmpty()) "Nothing needs you. ${open.size} can wait." else "Needs you:\n" + now.joinToString("\n") { "• ${it.take(160)}" } + "\n${open.size - now.size} others can wait.") + if (hidden > 0) "\nI left out $hidden with codes." else "")
    }

    private suspend fun message(p: Progress, text: String): Finding {
        val service = GuardService.current ?: return Finding(false, "The guard is off.")
        if (!People.allowed(context)) return Finding(false, "I need your contacts to find ${p.duty.what}. Allow it on Pixie's page.")
        note(p, "Finding ${p.duty.what}")
        val people = People.find(context, p.duty.what).ifEmpty { People.nearest(context, p.duty.what) }
        val sure = People.find(context, p.duty.what, sounds = false).size == 1
        val person = when {
            people.isEmpty() -> return Finding(false, "I couldn't find ${p.duty.what} in your contacts.")
            sure -> people[0]
            else -> { val names = people.take(6).map { "${it.name}, ${it.number}" }; AskPerson.ask(service, "Who is ${p.duty.what}?", names)?.let { a -> people.getOrNull(names.indexOf(a)) } ?: return Finding(false, "Okay, I didn't send it.") }
        }
        val app = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null } ?: return Finding(false, "WhatsApp isn't on this phone.")
        // The plan was agreed to before the answer was known, so an answer from the web is always shown once more.
        val said = onScreen {
            if ((p.duty.text == Plans.RESULT || !sure) && !Me.alone(context) && !service.confirm("Send to ${person.name}? \"${text.take(300)}\"", "Send")) return@onScreen "no"
            service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send?phone=${People.international(context, person.number)}&text=${Uri.encode(text)}")).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (sendWhatsApp(app, text)) "sent" else "stuck"
        }
        return when (said) { "sent" -> Finding(true, "Sent to ${person.name}."); "stuck" -> Finding(false, "The message to ${person.name} is written, but I couldn't press send."); else -> Finding(false, "Okay, I didn't send it.") }
    }

    private suspend fun operate(d: Duty): Finding {
        val manager = context.packageManager
        val apps = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(manager).toString() to it.activityInfo.packageName }
        val name = Assistant.bestApp(d.what, apps.map { it.first }) ?: return Finding(false, "I couldn't find ${d.what} on this phone.")
        val app = apps.first { it.first == name }.second
        if (Hands.isMoney(app)) return Finding(false, Hands.MONEY)
        val ok = onScreen { Agent(service, this, talker).run(name, manager.getLaunchIntentForPackage(app), d.text) }
        return if (ok == true) Finding(true, "Done in $name.") else Finding(false, "I didn't finish this in $name.")
    }

    private fun open(d: Duty): Finding {
        val r = Assistant(context).action("open ${d.what}")
        val go = r?.open ?: return Finding(false, r?.say ?: "I couldn't find ${d.what}.")
        return runCatching { (GuardService.current ?: context).startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Finding(true, r.say) }.getOrDefault(Finding(false, "I couldn't open ${d.what}."))
    }

    private fun remind(d: Duty): Finding {
        val at = LocalTime.parse(d.what)
        val label = d.text.ifEmpty { "Reminder" }
        val later = Regex("\\b(tomorrow|kal)\\b").containsMatchIn(Hands.squash(mission.said)) && at.isAfter(LocalTime.now())
        val from = GuardService.current ?: context
        // An alarm rings at the next such time. Tomorrow at a later hour than now would ring today, so that goes into the calendar.
        val go = if (!later) Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, at.hour).putExtra(AlarmClock.EXTRA_MINUTES, at.minute).putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        else LocalDateTime.of(LocalDate.now().plusDays(1), at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli().let { t -> Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, label).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, t).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, t + 15 * 60_000L) }
        return runCatching { from.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Trace.log("reminder ${d.what} later=$later"); Finding(true, if (later) "I filled it into your calendar for tomorrow. Tap save there." else "Your clock app got an alarm for ${d.what}: $label.") }
            .getOrDefault(Finding(false, if (later) "I couldn't open a calendar app." else "I couldn't reach your clock app."))
    }

    companion object {
        private fun short(title: String) = if (title.length <= 70) title else title.take(70).substringBeforeLast(' ').trimEnd(',', '-', '(') + "…"

        /** Listings that share most words with the product. */
        fun near(all: List<Listing>, product: String): List<Listing> {
            val words = Hands.squash(product).split(' ').filter { it.length > 1 }
            fun shared(l: Listing) = Hands.squash(l.title).let { t -> words.count { it in t || it.replace(" ", "") in t.replace(" ", "") } }
            return all.filter { words.isEmpty() || shared(it) * 2 >= words.size }.sortedByDescending(::shared).distinctBy { Hands.squash(it.title) + it.price }.take(8)
        }
        /** A price far below the others is a spare part or a trick. */
        fun cheapest(list: List<Listing>): Listing? { val middle = list.map { it.price }.sorted().getOrNull(list.size / 2) ?: return null; return list.filter { it.price * 5 >= middle * 2 }.minByOrNull { it.price } }
    }
}
