package com.paras.scrollguard

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * One press or one text, as it was shown to Pixie. [title] is the name on a row without its details, [beside] is what else
 * could have been pressed there, [down] means that it was found by scrolling, and [on] is what a switch was set to.
 * [also] holds other names that turned out to be the same button.
 */
class Shown(
    val app: String, val label: String, val id: String, val typed: String? = null, val ai: String? = null,
    val title: String = label, val beside: List<String> = emptyList(), val down: Boolean = false, val on: Boolean? = null, val oneOf: Boolean = false,
    val also: List<String> = emptyList(),
) {
    fun line() = if (ai != null) when (ai) { JUDGE -> "Read and decide"; FILL -> "Answer the questions"; else -> "Write a reply" } else if (typed != null) "Type \"${typed.take(30)}\"" else "Tap ${label.ifEmpty { id }.take(40)}"
    fun with(title: String = this.title, beside: List<String> = this.beside, on: Boolean? = this.on, oneOf: Boolean = this.oneOf, also: List<String> = this.also) = Shown(app, label, id, typed, ai, title, beside, down, on, oneOf, also)

    fun json(): JSONObject = JSONObject().put("app", app).put("label", label).put("id", id).apply {
        if (typed != null) put("typed", typed)
        if (ai != null) put("ai", ai)
        if (title != label) put("title", title)
        if (beside.isNotEmpty()) put("beside", JSONArray(beside))
        if (down) put("down", true)
        if (on != null) put("on", on)
        if (oneOf) put("oneOf", true)
        if (also.isNotEmpty()) put("also", JSONArray(also))
    }

    companion object {
        const val JUDGE = "judge"; const val FILL = "fill"; const val REPLY = "reply"
        private fun list(o: JSONObject, name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        fun from(o: JSONObject) = o.optString("label").let { label ->
            Shown(o.getString("app"), label, o.optString("id"), if (o.has("typed")) o.getString("typed") else null, if (o.has("ai")) o.getString("ai") else null,
                o.optString("title", label), list(o, "beside"), o.optBoolean("down"), if (o.has("on")) o.getBoolean("on") else null, o.optBoolean("oneOf"), list(o, "also"))
        }
    }
}

/** What a step was: a kind of choice such as "person", and the words chosen. */
class Mark(val kind: String, val value: String)

/** A job that was shown once. [marks] says which steps can be different next time. They are null until the Learner has looked at it. */
class Routine(val name: String, val steps: List<Shown>, val goal: String = "", val marks: Map<Int, Mark>? = null, val rules: String = "") {
    fun with(goal: String = this.goal, marks: Map<Int, Mark>? = this.marks, rules: String = this.rules, steps: List<Shown> = this.steps) = Routine(name, steps, goal, marks, rules)

    /** Keeps the names under which buttons were found this time, so that next time it needs no thinking. */
    fun remember(names: Map<Int, String>) = with(steps = steps.mapIndexed { i, s -> names[i]?.takeIf { n -> (s.also + s.label).none { Label.sq(it) == Label.sq(n) } }?.let { s.with(also = (s.also + it).takeLast(4)) } ?: s })
}

/** One time a job was done: with which choices, and how it ended. Kept on this phone only. */
class Run(val name: String, val values: List<String>, val changes: String, val ok: Boolean, val why: String, val at: Long, val log: List<Entry> = emptyList()) {
    /** The step log as text, one line for each step. */
    fun text() = log.joinToString("\n") { e -> java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ENGLISH).format(java.util.Date(e.at)) + "  ${e.step}  ${e.who}: ${e.what}" }
}

object Runs {
    private const val KEY = "runs"
    fun all(context: Context): List<Run> = runCatching {
        JSONArray(Prefs(context).sp.getString(KEY, "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { o -> Run(o.getString("name"), o.getJSONArray("values").let { v -> (0 until v.length()).map(v::getString) }, o.optString("changes"), o.getBoolean("ok"), o.optString("why"), o.getLong("at"),
            o.optJSONArray("log")?.let { l -> (0 until l.length()).map { n -> l.getJSONObject(n).let { e -> Entry(e.getLong("at"), e.getInt("step"), e.getString("who"), e.getString("what")) } } }.orEmpty()) } } }
    }.getOrDefault(emptyList())
    fun add(context: Context, run: Run) = store(context, (all(context) + run).takeLast(40))
    fun forget(context: Context, name: String) = store(context, all(context).filterNot { it.name == name })

    /** The job that is running right now, line by line. */
    @Volatile var live: Run? = null
    private fun store(context: Context, list: List<Run>) = Prefs(context).sp.edit().putString(KEY, JSONArray().apply {
        // The full step logs of the last twelve runs are kept, and only the result of the older ones.
        list.forEachIndexed { i, r -> put(JSONObject().put("name", r.name).put("values", JSONArray(r.values)).put("changes", r.changes).put("ok", r.ok).put("why", r.why).put("at", r.at).apply {
            if (i >= list.size - 12 && r.log.isNotEmpty()) put("log", JSONArray().apply { r.log.forEach { e -> put(JSONObject().put("at", e.at).put("step", e.step).put("who", e.who).put("what", e.what)) } })
        }) }
    }.toString()).apply()

    /** "Do it again". */
    val again = Regex("(please )?((do|repeat|run) (it|that|this|the same|the last (job|one))( job| thing)?( once)?( again| once more)|(the )?same again( please)?|repeat (the )?last (job|one)|phir se (karo|kar do)|wahi (phir se )?(karo|kar do))( please)?")
}

/** Jobs that a person showed once. Kept on this phone only. */
object Routines {
    private const val KEY = "routines"

    fun all(context: Context): List<Routine> = runCatching {
        val a = JSONArray(Prefs(context).sp.getString(KEY, "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { r ->
            Routine(r.getString("name"), r.getJSONArray("steps").let { s -> (0 until s.length()).map { i -> Shown.from(s.getJSONObject(i)) } }, r.optString("goal"),
                r.optJSONArray("marks")?.let { m -> (0 until m.length()).associate { i -> m.getJSONObject(i).let { it.getInt("step") to Mark(it.getString("kind"), it.getString("value")) } } }, r.optString("rules"))
        } }
    }.getOrDefault(emptyList())

    private fun store(context: Context, list: List<Routine>) {
        val a = JSONArray()
        list.forEach { r -> a.put(JSONObject().put("name", r.name).put("steps", JSONArray().apply { r.steps.forEach { put(it.json()) } }).put("goal", r.goal).put("rules", r.rules).apply {
            r.marks?.let { m -> put("marks", JSONArray().apply { m.forEach { (i, k) -> put(JSONObject().put("step", i).put("kind", k.kind).put("value", k.value)) } }) }
        }) }
        Prefs(context).sp.edit().putString(KEY, a.toString()).apply()
    }

    fun get(context: Context, name: String) = all(context).firstOrNull { Hands.squash(it.name) == Hands.squash(name) }
    /** A job with the same name is replaced where it stands in the list. */
    fun save(context: Context, routine: Routine) {
        val list = all(context)
        val i = list.indexOfFirst { Hands.squash(it.name) == Hands.squash(routine.name) }
        store(context, if (i < 0) list + routine else list.mapIndexed { n, r -> if (n == i) routine else r })
    }
    fun forget(context: Context, name: String) { store(context, all(context).filterNot { it.name == name }); Runs.forget(context, name) }

    class Asked(val routine: Routine, val wish: String, val times: Int)

    private val start = Regex("^(please )?(can you |could you )?((do|run|start|repeat|play|open) )?((the|my) )?")

    /** "Do Swiggy order with butter chicken" or "do quiet the chat 3 times". What follows the name is a wish, in the person's own spelling. */
    fun asked(said: String, routines: List<Routine>): Asked? {
        val times = Regex("\\b(\\d+) times\\b").find(Commands.normalize(said))?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val s = said.replace(Regex("\\b\\w+ times\\b", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?')
        match(s, routines)?.let { return Asked(it, "", times) }
        val told = Regex("^(please )?(can you |could you )?(do|run|start|repeat) ", RegexOption.IGNORE_CASE).containsMatchIn(s)
        val rest = s.substring(start.find(s.lowercase())!!.value.length)
        val words = rest.split(' ')
        return routines.sortedByDescending { it.name.length }.firstNotNullOfOrNull { r ->
            val name = Hands.squash(r.name).split(' ')
            if (words.size <= name.size) return@firstNotNullOfOrNull null
            val heard = Hands.squash(words.take(name.size).joinToString(" ")).split(' ')
            // "Dinner order with dosa" and "order dinner with dosa" both mean it. Without "do", the sentence must go on like a wish.
            val fits = heard == name || (name.size > 1 && heard.sorted() == name.sorted())
            val more = words.drop(name.size).joinToString(" ")
            if (fits && (told || Regex("^(with|but|for|to|at|saying|on)\\b", RegexOption.IGNORE_CASE).containsMatchIn(more))) Asked(r, more, times) else null
        }
    }

    /** "Do my Swiggy order", "run Swiggy order" or just the name. */
    fun match(said: String, routines: List<Routine>): Routine? {
        fun bare(s: String) = Hands.squash(s).replace(Regex("^(please )?(do|run|start|repeat|play|open)( the| my)? "), "").replace(Regex("^(my|the) "), "").replace(Regex(" (routine|again|now|please)$"), "").trim()
        val w = bare(said)
        return routines.firstOrNull { bare(it.name) == w }
    }
}

/** Works out which steps of a shown job were buttons and which were the person's own choice. */
object Learner {
    private val field = Regex("^(search|where|enter|type|add|new|create|compose|write|find|start)\\b.*")
    private const val DAYS = "today|tomorrow|tonight|yesterday|this week|next week|this weekend|next month|(mon|tues?|wed(nes)?|thu(rs)?|fri|sat(ur)?|sun)(day)?"
    private val same = listOf("day" to Regex("($DAYS)( \\d+)?"), "number" to Regex("\\d+"), "time" to Regex("\\d+ (min(ute)?s?|h(ou)?rs?|days?|weeks?|months?|years?)"))

    fun told(r: Routine, app: String): String = "Name: ${r.name}\nApp: $app\n" + r.steps.mapIndexedNotNull { i, s ->
        when {
            s.ai != null -> null
            s.typed != null -> "${i + 1} type \"${s.typed.take(120)}\""
            else -> {
                val more = s.label.removePrefix(s.title).trim().take(50)
                val name = s.title.ifEmpty { s.label }.ifEmpty { s.id.replace('_', ' ') }
                "${i + 1} tap \"$name\"" + (if (more.isEmpty() || s.title == s.label) "" else " ($more)") + if (s.beside.isEmpty()) "" else "; beside it: ${s.beside.take(4).joinToString(", ")}"
            }
        }
    }.joinToString("\n")

    /** Joins what the model answered with what the words themselves already say. */
    fun marks(answer: String, steps: List<Shown>): Map<Int, Mark> {
        val given = Regex("(?m)^\\s*(\\d+)[.)]?\\s+([^:\\n]{2,24}):\\s*(.+)$").findAll(answer.substringBefore("GOAL")).associate { it.groupValues[1].toInt() - 1 to Mark(it.groupValues[2].trim().lowercase(), it.groupValues[3].trim().trim('"')) }
        val marks = LinkedHashMap<Int, Mark>()
        steps.forEachIndexed { i, s ->
            if (s.ai != null) return@forEachIndexed
            if (s.typed != null) { marks[i] = Mark(given[i]?.kind ?: "text", s.typed); return@forEachIndexed }
            val title = s.title.ifEmpty { return@forEachIndexed }
            if (field.matches(Label.sq(title)) || title.endsWith("?")) return@forEachIndexed
            val own = same.firstOrNull { (_, rx) -> rx.matches(Label.sq(title)) && s.beside.any { rx.matches(Label.sq(it)) } }?.first ?: if (s.oneOf) "option" else null
            val m = given[i] ?: own?.let { Mark(it, title) } ?: return@forEachIndexed
            if (m.kind == "button" || Regex("\\d+ (items?|selected)").matches(Label.sq(m.value))) return@forEachIndexed
            marks[i] = Mark(m.kind, if (Label.inside(Label.sq(m.value), Label.sq(title))) m.value else title)
        }
        return marks
    }

    fun goal(answer: String) = Regex("GOAL:\\s*(.+)").find(answer)?.groupValues?.get(1)?.trim()?.trimEnd('.').orEmpty()

    /** Without the model, only the plain rules decide. It is looked at again once the model is there. */
    fun learn(r: Routine, app: String, brain: Brain?): Routine {
        val answer = brain?.ask(Skills.LEARN, told(r, app), 260) ?: return r
        Trace.log("learned [${answer.replace("\n", " / ")}]")
        return r.with(goal = goal(answer), marks = marks(answer, r.steps))
    }
}

/** What can be chosen in a job, what it was last time, and how a request changes it. */
class JobPlan(private val job: Routine, private val app: String) {
    class Choice(val kind: String, val value: String, val typed: Boolean)

    private val steps = job.steps
    val marks: Map<Int, Mark> = job.marks ?: Learner.marks("", steps)
    /** For each step, which choice it belongs to and the words that stand for it. */
    private val part = arrayOfNulls<Pair<Int, String>>(steps.size)
    var choices: List<Choice> = emptyList()
        private set
    /** Options that a request asked for, although nobody knew that they were one. Worth remembering. */
    val found = LinkedHashMap<Int, Mark>()

    init {
        val list = ArrayList<Choice>()
        fun slot(kind: String, value: String, typed: Boolean): Int {
            list.indexOfFirst { Label.sq(it.value) == Label.sq(value) }.let { if (it >= 0) return it }
            list += Choice(kind, value, typed)
            return list.size - 1
        }
        steps.forEachIndexed { i, s -> if (s.typed != null) part[i] = slot(marks[i]?.kind ?: "text", s.typed, true) to s.typed }
        steps.forEachIndexed { i, s ->
            if (s.typed != null || s.ai != null) return@forEachIndexed
            // What was typed and then picked from the results is one choice.
            val hit = list.indexOfFirst { Label.sq(it.value).length > 2 && Label.inside(Label.sq(it.value), Label.sq(s.label)) }
            if (hit >= 0) part[i] = hit to list[hit].value else marks[i]?.let { part[i] = slot(it.kind, it.value, false) to it.value }
        }
        // In the order of the job.
        val order = part.mapNotNull { it?.first }.distinct()
        choices = order.map { list[it] }
        part.indices.forEach { i -> part[i] = part[i]?.let { order.indexOf(it.first) to it.second } }
    }

    val last: List<String> get() = choices.map { it.value }
    /** The kind of choice that a step belongs to, or null for a plain button. */
    fun kindOf(step: Int): String? = part[step]?.let { choices[it.first].kind }

    fun question(wish: String) = "Job: ${job.name}, $app\n" + choices.withIndex().joinToString("\n") { "${it.index + 1} ${it.value.kind}: ${it.value.value}" } + "\nWish: $wish"

    /** The model's answer as one value for each choice. */
    fun read(answer: String, wish: String): List<String> {
        val new = last.toMutableList()
        Regex("(?m)^\\s*(\\d+)[.)]?\\s+(?:[^:\\n]{2,24}:\\s*)?(.+)$").findAll(answer).forEach { m ->
            val i = m.groupValues[1].toInt() - 1
            val v = m.groupValues[2].trim().trim('"')
            if (i in new.indices && Label.sq(v).isNotEmpty() && v.length < 300) new[i] = v
        }
        if (new.size == 1 && Label.sq(new[0]) == Label.sq(last[0])) bare(wish).let { if (it.isNotEmpty()) new[0] = it }
        return new
    }

    private fun options(i: Int): List<String> = if (choices[i].typed) emptyList() else steps.indices.filter { part[it]?.first == i && steps[it].typed == null }.flatMap { steps[it].beside }.filter { Label.sq(it).length > 1 || Label.sq(it).toIntOrNull() != null }

    /**
     * Puts every word of the wish where it belongs, if the first answer missed or mixed something: "send invoice today" is a text
     * and a day. [which] asks the model about words that are left over, and [isName] knows the contacts.
     */
    fun settle(first: List<String>, wish: String, isName: (String) -> Boolean = { false }, which: (String) -> String?): List<String> {
        val old = last
        val new = first.toMutableList()
        fun same(a: String, b: String) = Label.nq(a) == Label.nq(b)
        fun offers(i: Int, v: String) = options(i).any { Label.nq(it).split(' ').containsAll(Label.nq(v).split(' ')) }
        // INOX is no film. It stood beside the cinema.
        for (a in new.indices) {
            if (choices[a].typed || same(new[a], old[a]) || offers(a, new[a])) continue
            val b = new.indices.firstOrNull { it != a && !choices[it].typed && same(new[it], old[it]) && offers(it, new[a]) } ?: continue
            new[b] = new[a]; new[a] = old[a]
        }
        val who = choices.indices.firstOrNull { !choices[it].typed && Regex("person|chat|contact|friend|name|group").containsMatchIn(choices[it].kind) }
        if (who != null && same(new[who], old[who])) wish.split(' ').firstOrNull { w -> Label.sq(w).length > 2 && Label.sq(w) !in small && Label.sq(w) !in Label.words(old[who]) && isName(w) }?.let { w ->
            new[who] = w
            for (a in new.indices) if (a != who && Label.sq(new[a]).substringBefore(' ') == Label.sq(w)) new[a] = new[a].substringAfter(' ', "").ifEmpty { old[a] }
        }
        for (b in new.indices) {
            if (choices[b].typed || !same(new[b], old[b])) continue
            val x = options(b).sortedByDescending { it.length }.firstOrNull { Label.inside(Label.nq(it), Label.nq(wish)) } ?: continue
            for (a in new.indices) if (a != b && choices[a].typed && Label.inside(Label.nq(x), Label.nq(new[a])) && !same(new[a], x)) new[a] = without(new[a], x)
            new[b] = x
        }
        // An option that was never seen as a choice.
        for ((i, s) in steps.withIndex()) {
            if (s.typed != null || s.ai != null || part[i] != null) continue
            val x = s.beside.sortedByDescending { it.length }.firstOrNull { o -> (Label.nq(o).length > 3 || Label.nq(o).toIntOrNull() != null) && Label.sq(o) !in functions && Label.inside(Label.nq(o), Label.nq(wish)) && new.none { Label.inside(Label.nq(o), Label.nq(it)) } } ?: continue
            choices = choices + Choice("option", s.title, false)
            part[i] = choices.size - 1 to s.title
            found[i] = Mark("option", s.title)
            new += x
        }
        // "3 seats" on a button that only says 3.
        for (i in new.indices) if (last[i].toIntOrNull() != null) Regex("\\d+").find(Label.nq(new[i]))?.let { new[i] = it.value }
        for ((from, to) in unused(new, wish)) {
            val all = wish.split(' ')
            val words = all.subList(from, to).joinToString(" ")
            val i = Regex("\\d+").find(which(choices.withIndex().joinToString("\n") { "${it.index + 1} ${it.value.kind}: ${new[it.index]}" } + "\nWish: $wish\nNot used yet: $words").orEmpty())?.value?.toIntOrNull()?.minus(1) ?: continue
            if (i !in new.indices) continue
            if (same(new[i], last[i]) && last[i].toIntOrNull() == null) new[i] = words
            else if (choices[i].typed) {
                // The words stand next to what is already there.
                val n = new[i].split(' ').size
                (0..all.size - n).firstOrNull { same(all.subList(it, it + n).joinToString(" "), new[i]) }?.let { new[i] = all.subList(minOf(from, it), maxOf(to, it + n)).joinToString(" ") }
            }
        }
        return new
    }

    /** Runs of words in the wish that no choice has taken. */
    private fun unused(new: List<String>, wish: String): List<Pair<Int, Int>> {
        val all = wish.split(' ')
        val used = BooleanArray(all.size)
        for (v in new) { val n = v.split(' ').size; for (i in 0..all.size - n) if (Label.nq(all.subList(i, i + n).joinToString(" ")) == Label.nq(v)) for (j in i until i + n) used[j] = true }
        val runs = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < all.size) {
            if (used[i] || Label.sq(all[i]) in small) { i++; continue }
            var j = i
            while (j < all.size && !used[j]) j++
            var end = j
            while (end > i && Label.sq(all[end - 1]) in small) end--
            if (end > i) runs += i to end
            i = j
        }
        return runs.take(3)
    }

    private fun without(text: String, part: String): String {
        val words = text.split(' ').toMutableList()
        val n = Label.nq(part).split(' ').size
        val i = (0..words.size - n).firstOrNull { Label.nq(words.subList(it, it + n).joinToString(" ")) == Label.nq(part) } ?: return text
        repeat(n) { words.removeAt(i) }
        while (words.isNotEmpty() && Label.sq(words.last()) in setOf("for", "in", "on", "by", "at", "to")) words.removeAt(words.size - 1)
        return words.joinToString(" ")
    }

    fun wants(values: List<String>): List<Want> = steps.mapIndexed { i, s ->
        val p = part[i]
        val v = p?.let { values[it.first] }
        when {
            s.ai != null -> Want(s, "", null)
            s.typed != null -> Want(s, v ?: s.typed, v)
            else -> {
                val label = s.label.ifEmpty { s.id.replace('_', ' ') }
                val now = if (p == null) label else label.replace(Regex(Regex.escape(p.second), RegexOption.IGNORE_CASE)) { v!! }
                val clean = Label.clean(now)
                Want(s, if (v == null || Label.sq(v) in Label.sq(clean)) clean else now, v)
            }
        }
    }

    /** What is different this time, in words. */
    fun changes(values: List<String>): String = choices.indices.filter { Label.sq(values[it]) != Label.sq(choices[it].value) }.joinToString(", ") { "${choices[it].kind}: ${values[it]}" }

    companion object {
        private val small = "with but for to at by on of in the a an this time instead please that saying say tell and make it do play use take choose using from via as only now again message send put called go get order book watch".split(' ').toSet()
        /** Words on nearly every screen. They are never an option, even if a wish happens to contain them. */
        private val functions = "back cancel close search share save send call message done more menu home next profile settings help edit".split(' ').toSet()
        /** Leaves out what is only polite, so that "veg biryani for me please" is about veg biryani. */
        fun tidy(wish: String) = wish.trim().trimEnd('.', '!', '?').replace(Regex("^((hey|hi|please|can you|could you|will you)\\b[, ]*)+", RegexOption.IGNORE_CASE), "").replace(Regex("(\\s+(for me|for us|please|right now|quickly|thanks|thank you))+$", RegexOption.IGNORE_CASE), "").trim()
        private fun bare(wish: String) = wish.replace(Regex("^((please|can you|could you|i want( to)?|get( me)?|order|book|with|but|for|to|at|saying|say|that|play|by|on|of|some|make it|this time|instead)\\b\\s*)+", RegexOption.IGNORE_CASE), "").replace(Regex("\\s*\\b(this time|instead|please)$", RegexOption.IGNORE_CASE), "").trim()
    }
}

/** Notes what is pressed while a person shows a job. Passwords and payment apps are never noted. */
class Watcher(private val service: GuardService, val name: String) {
    private val steps = ArrayList<Shown>()
    val count: Int get() = steps.size
    @Volatile var blocked: String? = null
        private set

    /** The last few screens, because the one that was pressed is often gone when Android tells about it. */
    private val screens = ArrayDeque<Pair<Long, Hands.Screen>>()
    private var scrolled = false
    @Volatile private var done = false
    /** A switch that was just pressed. Its new state is read a moment later. */
    private var pending = -1
    private var pressedAt = 0L

    init {
        Thread({
            val eyes = Hands(service)
            while (!done) {
                runCatching { eyes.screen(names = true) }.getOrNull()?.takeUnless { Hands.isMoney(it.app) }?.let(::seen)
                Thread.sleep(350)
            }
        }, "watcher").start()
    }

    @Synchronized private fun seen(screen: Hands.Screen) {
        val now = android.os.SystemClock.uptimeMillis()
        screens.addLast(now to screen)
        while (screens.size > 4) screens.removeFirst()
        if (pending >= 0 && now - pressedAt > 500) {
            val s = steps.getOrNull(pending)
            if (s != null) screen.items.firstOrNull { it.label == s.label || it.title == s.title }?.on?.let { on -> steps[pending] = s.with(on = on, oneOf = screen.items.count { it.on != null } > 1) }
            pending = -1
        }
    }

    @Synchronized fun see(event: AccessibilityEvent) {
        val app = event.packageName?.toString().orEmpty()
        if (app.isEmpty() || app == service.packageName || app == "com.android.systemui") return
        if (Hands.isMoney(app)) { blocked = "I stopped before the payment app."; return }
        if (blocked != null || event.isPassword) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) { scrolled = true; return }
        val node = event.source
        if (node?.isPassword == true) return
        val id = node?.viewIdResourceName.orEmpty().substringAfter("id/", "")
        val said = event.text.joinToString(" ").trim()
        var label = (said.ifEmpty { event.contentDescription?.toString().orEmpty() }.ifEmpty { node?.contentDescription?.toString().orEmpty() }).replace(Regex("\\s+"), " ").take(80)
        val before = steps.size
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (label.isEmpty() && id.isEmpty()) return
                // A home screen icon only opens an app. The next press says which one.
                if (Regex("launcher|\\.home$").containsMatchIn(app)) return
                Hands.refuse(label)?.let { blocked = "I left out \"${label.take(30)}\" and stopped there."; return }
                // A tap into a box is part of typing.
                if (node?.isEditable == true) return
                val first = event.text.map { it.toString().trim() }.firstOrNull { it.isNotEmpty() }?.takeIf { event.text.size > 1 }
                val screen = screens.reversed().map { it.second }.firstOrNull { s -> s.app == app && find(s, label, first, id) >= 0 }
                val at = screen?.let { find(it, label, first, id) } ?: -1
                val item = screen?.items?.getOrNull(at)
                if (label.isEmpty()) label = item?.label.orEmpty()
                val beside = if (at < 0) emptyList() else screen!!.items.withIndex().filter { it.index != at && !it.value.box }.sortedBy { kotlin.math.abs(it.index - at) }.take(6).sortedBy { it.index }.map { Label.light(it.value.title).take(40) }.distinct()
                steps += Shown(app, label, id, title = first ?: item?.title?.takeIf { it.isNotEmpty() && Label.sq(it) in Label.sq(label) } ?: label, beside = beside, down = scrolled, on = item?.on, oneOf = item?.on != null && screen!!.items.count { it.on != null } > 1)
                scrolled = false
                pending = steps.size - 1
                pressedAt = android.os.SystemClock.uptimeMillis()
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val text = node?.text?.toString() ?: said
                if (text.isBlank()) return
                // Every letter is an event. Only the finished text counts.
                val last = steps.lastOrNull()
                if (last?.typed != null && last.app == app && last.id == id) steps.removeAt(steps.size - 1)
                steps += Shown(app, "", id, text)
                scrolled = false
            }
        }
        if (steps.size != before) Trace.log("watched ${steps.size}: ${steps.last().line()} beside ${steps.last().beside}")
    }

    private fun find(s: Hands.Screen, label: String, first: String?, id: String): Int {
        s.items.indexOfFirst { label.isNotEmpty() && Label.sq(it.label) == Label.sq(label) }.let { if (it >= 0) return it }
        s.items.indexOfFirst { first != null && Label.sq(it.title) == Label.sq(first) }.let { if (it >= 0) return it }
        s.items.indexOfFirst { label.isNotEmpty() && Label.inside(Label.sq(label), Label.sq(it.label)) }.let { if (it >= 0) return it }
        return if (id.isEmpty()) -1 else s.items.indices.singleOrNull { s.items[it].id == id } ?: -1
    }

    /** A place where Pixie shall think for itself: decide, answer questions or write. */
    @Synchronized fun think(kind: String) { steps += Shown(steps.lastOrNull()?.app.orEmpty(), "", "", ai = kind); Trace.log("watched ${steps.size}: ${steps.last().line()}") }

    @Synchronized fun result(): Routine { done = true; return Routine(name, steps.toList()) }
    fun end() { done = true }

    companion object {
        const val EVENTS = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        /** Scrolling is watched for the feeds as well, so it stays when the lesson is over. */
        private const val ONLY = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        fun listen(info: AccessibilityServiceInfo) { info.packageNames = null; info.eventTypes = info.eventTypes or EVENTS }
        fun rest(info: AccessibilityServiceInfo) { info.eventTypes = info.eventTypes and ONLY.inv() }
    }
}
