package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking

/** One thing on the screen that can be pressed, written into or read. [title] is the first text on a row, and [id] is the app's own name for it. */
class Item(val label: String, val box: Boolean = false, val filled: String = "", val on: Boolean? = null, val title: String = label, val id: String = "") {
    fun line(n: Int) = when {
        box -> "$n box \"$label\" (${filled.ifEmpty { "empty" }})"
        on != null -> "$n switch \"$label\" (${if (on) "on" else "off"})"
        else -> "$n \"$label\""
    }
}

/** What to do next. */
sealed interface Move {
    data class Tap(val index: Int) : Move
    data class Type(val text: String) : Move
    data class Scroll(val down: Boolean) : Move
    data object Back : Move
    data object Done : Move
    data object Stuck : Move
}

/** Turns the model's answer into a move, and corrects the mistakes that a small model often makes. */
object Steps {
    private val empty = setOf("the", "a", "an", "to", "on", "in", "of", "for", "and", "my", "me", "turn", "set", "open", "group", "that", "this", "it", "with", "from", "at", "is", "app", "please", "make", "put", "send", "show", "go", "off", "change")

    private fun words(s: String) = Hands.squash(s).split(' ').filter { it.length > 2 && it !in empty }
    /** How many of the goal's own words stand on this item. */
    private fun shared(goal: Set<String>, label: String) = words(label).toSet().count { it in goal }

    fun parse(answer: String, count: Int): Move {
        val a = answer.trim().lineSequence().firstOrNull().orEmpty().trim().trim('"', '.', '`')
        Regex("^(?:tap|press|click)?\\s*(\\d+)\\b", RegexOption.IGNORE_CASE).find(a)?.let { m -> val n = m.groupValues[1].toInt(); return if (n in 1..count) Move.Tap(n - 1) else Move.Stuck }
        Regex("^type\\s+(?:\\d+\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(a)?.let { return Move.Type(it.groupValues[1].trim('"')) }
        val l = a.lowercase()
        return when {
            l.startsWith("scroll") -> Move.Scroll("up" !in l)
            l.startsWith("back") -> Move.Back
            l.startsWith("done") -> Move.Done
            else -> Move.Stuck
        }
    }

    /**
     * [done] holds the labels pressed so far. A thing pressed twice means that the goal was reached the first time.
     * If exactly one item carries the goal's own word and the model chose something unrelated, that item is the better choice.
     */
    fun check(move: Move, goal: String, items: List<Item>, done: List<String>): Move {
        if (move !is Move.Tap) return move
        val wanted = words(goal).toSet()
        val chosen = items[move.index]
        // A search box wants words, and the goal has them.
        if (chosen.box && chosen.filled.isEmpty() && Regex("\\b(search|find)").containsMatchIn(Hands.squash(chosen.label))) return Move.Type(words(goal).joinToString(" "))
        val fresh = items.withIndex().filter { !it.value.box && it.value.label !in done }
        if (shared(wanted, chosen.label) == 0) {
            val best = fresh.map { it.index to shared(wanted, it.value.label) }.filter { it.second > 0 }
            val top = best.maxOfOrNull { it.second }
            best.filter { it.second == top }.singleOrNull()?.let { return Move.Tap(it.first) }
        }
        return if (chosen.label in done) Move.Done else move
    }

    /** Buttons that send something to other people. Pixie asks before pressing them. */
    fun reachesOthers(label: String) = Regex("^(send|post|share|tweet|publish|reply|call|voice call|video call|submit|comment)( now| message)?$").matches(Hands.squash(label))
}

/**
 * Uses an app step by step for a goal: looks at the screen, lets the on-device model pick one step, does it, looks again.
 * The Stop button is always on screen, it ends after [LIMIT] steps, and the rules in [Hands] hold for every press.
 */
class Agent(private val service: GuardService, private val hands: Hands, private val talker: Talker) {
    /** True if the goal was reached. */
    fun run(app: String, open: Intent?, goal: String): Boolean {
        val done = ArrayList<String>()
        val pressed = ArrayList<String>()
        fun over(text: String): Boolean { service.banner(null); hands.say(text); return text.startsWith("Done.") }
        service.banner("Opening $app")
        if (open != null) { service.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); done += "open $app"; hands.rest(1800) }
        runBlocking { talker.prepare(Config.agentSystem) }
        var last = ""
        var same = 0
        repeat(LIMIT) { n ->
            if (hands.stopped) return false
            val screen = hands.screen() ?: return over("I can't see this screen.")
            if (Hands.isMoney(screen.app)) return over(Hands.MONEY)
            if (screen.items.isEmpty()) { hands.rest(1200); return@repeat }
            val question = "Goal: $goal\nDone: ${done.takeLast(6).joinToString(", ").ifEmpty { "nothing" }}\nApp: $app\n" + screen.items.withIndex().joinToString("\n") { it.value.line(it.index + 1) } + "\nNext:"
            if (hands.stopped) return false
            service.banner("Step ${n + 1}: looking")
            val answer = runBlocking { talker.quick(Config.agentSystem, question) } ?: return over("I can't think right now. Try again in a moment.")
            if (hands.stopped) return false
            val move = Steps.check(Steps.parse(answer, screen.items.size), goal, screen.items, pressed)
            Trace.log("agent step ${n + 1} [$answer] -> $move ${(move as? Move.Tap)?.let { screen.items[it.index].label.take(40) }.orEmpty()}")
            // The model needs a moment to read its instructions again. Doing that while the app reacts saves time.
            when (move) {
                is Move.Tap -> {
                    val item = screen.items[move.index]
                    Hands.refuse(item.label)?.let { return over(it) }
                    if (Steps.reachesOthers(item.label) && !Me.alone(service) && !service.confirm("Press ${item.label}?", item.label)) return over("Okay, I stopped before pressing ${item.label}.")
                    service.banner("Step ${n + 1}: tapping ${item.label.take(30)}")
                    if (!hands.pressItem(screen, move.index)) return over("I couldn't tap ${item.label.take(30)}.")
                    done += "tap ${item.label.take(40)}"; pressed += item.label
                    if (Hands.squash(item.label).startsWith("send")) { hands.rest(600); return over("Done.") }
                    // A switch that belongs to the goal ends the job.
                    if (item.on != null) { hands.rest(600); return over("Done. ${item.label.take(40)} is ${if (item.on) "off" else "on"}.") }
                }
                is Move.Type -> { service.banner("Step ${n + 1}: typing"); if (!hands.write(move.text)) return over("I couldn't type there."); done += "type ${move.text}" }
                is Move.Scroll -> { service.banner("Step ${n + 1}: scrolling"); hands.scroll(move.down, 1); done += "scroll ${if (move.down) "down" else "up"}" }
                Move.Back -> { hands.back(); done += "back" }
                Move.Done -> return over("Done.")
                Move.Stuck -> return over("I got stuck here. You can take over.")
            }
            runBlocking { talker.prepare(Config.agentSystem) }
            hands.rest(900)
            val now = done.last() + screen.items.joinToString { it.label }
            same = if (now == last) same + 1 else 0
            last = now
            if (same >= 1) return over("I keep getting the same screen. You can take over.")
        }
        return over("That took too many steps. You can take over.")
    }

    companion object { const val LIMIT = 20 }
}

/** Uses the on-device model to understand requests that no fixed pattern covers. */
class Understand(private val context: Context) {
    /** Whether a sentence could be a request at all. Plain conversation skips the extra thinking. */
    fun maybe(said: String): Boolean = !isTalk(said) && (couldBeJob(said) && Routines.all(context).isNotEmpty() || Config.requestWords.any { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(said.lowercase()) })

    /** What was asked, or null if it is conversation. Call it off the main thread. */
    fun request(said: String, jobs: Boolean = true): Reply? {
        // A taught job that means the same comes first, because it is known to work.
        val tried = jobs && couldBeJob(said)
        if (tried) Assistant(context).byMeaning(said) { request(said, jobs = false) ?: Reply("I don't know how to do that yet. You can show it to me under Jobs.") }?.let { return it }
        val answer = runBlocking { Talker.shared(context).quick(Config.requestSystem, said) } ?: return null
        val line = answer.lineSequence().firstOrNull().orEmpty().trim()
        Trace.log("understood [$line]")
        return Assistant(context).understood(line, said, jobs = jobs && !tried).also { if (it == null) talk = said to android.os.SystemClock.elapsedRealtime() }
    }

    private fun isTalk(said: String) = talk?.let { it.first == said && android.os.SystemClock.elapsedRealtime() - it.second < 30_000 } == true

    /** The popup hands ordinary talk over to talk mode. The same sentence needs no second look there. */
    companion object {
        @Volatile private var talk: Pair<String, Long>? = null
        private val order = Regex("^(please |can you |could you |will you )*(i (want|need|would like)( you)?( to)?|get|order|book|reserve|mute|silence|quiet|stop the|play|put on|set|wake|take me|navigate|add|note|write|send|text|tell|let|start|turn|switch|make|do|find me|mangwa\\w*|laga|kar do)\\b")
        /** Sentences that ask for something to be done. Questions are left to the conversation. */
        fun couldBeJob(said: String) = Hands.squash(said).let { order.containsMatchIn(it) && !it.startsWith("tell me") && !it.startsWith("let s ") && it.split(' ').size in 2..20 }
    }
}
