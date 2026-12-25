package com.paras.scrollguard

/** What one agent knows: its instructions and a few examples, given as a short conversation because a small model learns best that way. */
class Skill(val title: String, val system: String, val shots: List<Pair<String, String>>)

/** Asks the model on this phone. Null means that it can't run right now. */
fun interface Brain { fun ask(skill: Skill, question: String, most: Int): String? }

/** One screen as the agents see it. */
class Look(val app: String, val items: List<Item>) {
    val key = app + items.joinToString("|") { "${it.label}/${it.on}/${it.filled}" }
    val boxes = items.filter { it.box }.map { it.label }.toSet()
}

/** The eyes and hands of the agents. Kept apart, so the agents can be tested without a phone. */
interface Phone {
    /** Looks until [enough] is true or the screen has settled. */
    fun look(enough: (List<Item>) -> Boolean): Look?
    fun press(index: Int): Boolean
    fun write(text: String): Boolean
    /** The search key of the keyboard. False if the box takes several lines, because there it could send a message. */
    fun enter(): Boolean
    fun scroll()
    fun back()
    /** All words on the screen, also those that can't be pressed, such as an error message. */
    fun text(): String = ""
}

/** One line of the step log: which agent did what, and when. */
class Entry(val at: Long, val step: Int, val who: String, val what: String)

/** What the agents may ask of the person and of the app. */
interface Company {
    val stopped: Boolean
    fun show(text: String)
    /** Before a button that reaches other people. */
    fun allow(label: String): Boolean
    /** The person does one step and says go on. */
    fun byHand(what: String): Boolean
    /** A thinking step: decide, answer or reply. Null if all is well, otherwise why it ends here. */
    fun think(kind: String): String?
    /** Fills in the questions on this screen, if there are any. True if something was filled in. */
    fun fill(): Boolean = false
    /** Something looks wrong. True if the person says to go on anyway. No answer means stop. */
    fun worry(why: String): Boolean = false
    /** Called for every line of the step log, while the job runs. */
    fun wrote(entry: Entry) = Unit
}

/** One step as it is wanted this time. [pick] is the person's choice in it, or null for a plain button. */
class Want(val step: Shown, val label: String, val pick: String?) {
    val typed get() = step.typed != null
    fun line() = if (step.ai != null) step.line() else if (typed) "Type \"${label.take(40)}\"" else "Tap ${(pick ?: label).take(40)}"
}

/** Words on buttons, compared without prices, times and counters. */
object Label {
    private val noise = Regex("[₹$€]\\s?[\\d,.]+|\\b\\d{1,2}[:.]\\d{2}\\s?([ap]m)?\\b|\\b\\d+(\\.\\d+)?\\s?(mins?|km|m|h|hrs?|hours?|%)?(?=\\W|$)", RegexOption.IGNORE_CASE)
    private val passing = Regex("[₹$€]\\s?[\\d,.]+|\\b\\d{1,2}[:.]\\d{2}\\s?([ap]m)?\\b|\\b\\d+\\s?(mins?|km)\\b", RegexOption.IGNORE_CASE)
    private val counts = mapOf("one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10")

    fun sq(s: String) = Hands.squash(s)
    fun clean(s: String) = s.replace(noise, " ").replace(Regex("\\s+"), " ").trim(' ', ',', '·', '-').ifEmpty { s }
    /** Leaves numbers alone that could be an option, such as "1 week". */
    fun light(s: String) = s.replace(passing, " ").replace(Regex("\\s+"), " ").trim(' ', ',', '·', '-').ifEmpty { s }
    /** "One week" and "1 week" are the same. */
    fun nq(s: String) = sq(s).split(' ').joinToString(" ") { counts[it] ?: it }
    fun words(s: String) = sq(s).split(' ').filter { it.isNotEmpty() }.toSet()
    fun inside(part: String, whole: String) = part.isNotEmpty() && " $part " in " $whole "
    fun has(label: String, words: String): Boolean { val l = sq(label).split(' '); return sq(words).split(' ').all { w -> l.any { it == w || (w.length > 3 && it.startsWith(w)) } } }
}

/**
 * Does a job that was shown once, on screens that may look different now.
 *
 * It is a graph of small agents around one notebook. Each does one thing and names who comes next:
 * Looker, Memory (the same button as last time), Helper (things in the way), Operator (picks a button that does the same),
 * Checker (sends a wrong pick back), Hands, and at the end the person. A Supervisor watches over all of them and stops the
 * job when something looks wrong. Nothing is pressed that deletes or pays, and every step is written down.
 */
class JobGraph(private val wants: List<Want>, private val phone: Phone, private val brain: Brain?, private val company: Company, private val rules: String = "", private val job: String = "") {
    class End(val ok: Boolean, val why: String)
    enum class Node { LOOK, MEMORY, CLEAR, OPERATOR, CHECKER, HANDS, HELPER, PERSON }

    // ---- The notebook ----
    private var at = 0
    private var look = Look("", emptyList())
    private var chosen = 0
    private var sure = false
    private var end: End? = null
    private val did = ArrayList<String>()
    private val skip = HashSet<String>()
    private val refused = HashSet<String>()
    private var helped = 0
    private var scrolled = 0
    private var scrolledFrom = ""
    private var first: Set<String>? = null
    private var typedNow = false
    private var filled = false
    private var backs = 0
    val log = ArrayList<Entry>()
    private val apps = wants.map { it.step.app }.filter { it.isNotEmpty() }.toSet()
    private val visits = HashMap<String, Int>()
    /** The last button was found by thinking, so the screen after it deserves a second look. */
    private var doubt = false
    /** Buttons that were found under another name, by step. */
    val names = LinkedHashMap<Int, String>()

    private val want get() = wants[at]
    private val next get() = wants.getOrNull(at + 1)

    fun run(): End {
        var node = Node.LOOK
        var turns = 0
        while (true) {
            end?.let { return it }
            if (company.stopped) return End(false, "")
            if (++turns > LIMIT) return End(false, "That took too many steps. You can take over.")
            node = when (node) {
                Node.LOOK -> look()
                Node.MEMORY -> memory()
                Node.CLEAR -> clear()
                Node.OPERATOR -> operator()
                Node.CHECKER -> checker()
                Node.HANDS -> hands()
                Node.HELPER -> helper()
                Node.PERSON -> person()
            }
        }
    }

    /** [trace] is the short form for the tests, and [what] is for people. */
    private fun note(who: String, what: String, trace: String) {
        Trace.log("job ${at + 1}/${wants.size} $trace")
        val e = Entry(System.currentTimeMillis(), at + 1, who, what)
        if (log.size < 80) log += e
        company.wrote(e)
    }
    private fun stop(why: String, ok: Boolean = false): Node { if (why.isNotEmpty()) note(if (ok) "Done" else "Stopped", why, "end"); end = End(ok, why); return Node.LOOK }
    private fun forward(): Node { at++; skip.clear(); refused.clear(); helped = 0; scrolled = 0; backs = 0; first = null; return Node.LOOK }

    private fun look(): Node {
        if (at >= wants.size) {
            // Nobody is told "Done" while the screen says something else.
            if (doubt) { doubt = false; phone.look { false }?.let { look = it }; (troubleIn(phone.text()) ?: opinion())?.let { return stop("I went through all steps, but it looks wrong: $it", ok = false) } }
            return stop("Done.", ok = true)
        }
        company.show("${at + 1} of ${wants.size}: ${want.line()}")
        want.step.ai?.let { kind -> company.think(kind)?.let { return stop(it) }; note("Worker", want.step.line(), "think $kind"); return forward() }
        look = phone.look { items -> if (want.typed) items.any { it.box } else known(want, items) != null } ?: return stop("I can't see this screen. You can take over.")
        if (company.stopped) return Node.LOOK
        if (Hands.isMoney(look.app)) return stop(Hands.MONEY)
        supervise()?.let { return it }
        if (first == null) first = look.boxes
        if (want.typed && look.boxes.isNotEmpty()) {
            if (!phone.write(want.label)) return stop("I couldn't type there. You can take over.")
            did += "type \"${want.label}\""; note("Hands", "Typed \"${want.label.take(80)}\"", "type"); typedNow = true
            return forward()
        }
        return Node.MEMORY
    }

    /** Presses the same button as last time, wherever it is now. That needs no thinking. */
    private fun memory(): Node {
        known(want, look.items)?.let { chosen = it; sure = true; return Node.HANDS }
        val word = Label.sq(want.label).substringBefore(' ')
        if (!want.typed && want.pick == null && word.length > 2 && look.items.any { Label.sq(it.label).substringBefore(' ') == "un$word" }) return stop("It was already done.", ok = true)
        // This step isn't needed here if the next one is possible already.
        val n = next
        if (want.pick == null && !want.typed && n != null && n.step.ai == null &&
            (if (n.typed) (look.boxes - first.orEmpty()).isNotEmpty() else n.pick != null && known(n, look.items) != null)) { note("Memory", "Skipped \"${want.label.take(40)}\". It isn't needed here.", "skip"); return forward() }
        return Node.CLEAR
    }

    /** Offers and tips are closed, lists are scrolled, and forms are filled in. */
    private fun clear(): Node {
        val j = look.items.indexOfFirst { away.matches(Label.sq(it.label)) && it.label !in skip }
        if (j >= 0 && !away.matches(Label.sq(want.label))) { note("Helper", "Closed \"${look.items[j].label.take(40)}\"", "close [${look.items[j].label}]"); skip += look.items[j].label; phone.press(j); return Node.LOOK }
        // Only for searching. In some chats the same key sends the message, and that is never done without asking.
        if (typedNow && look.boxes.isNotEmpty()) { typedNow = false; if (!Steps.reachesOthers(want.label) && phone.enter()) { note("Hands", "Pressed the search key", "enter"); return Node.LOOK } }
        if (want.step.down && helped == 0 && scrolled < 4 && !(scrolled > 1 && scrolledFrom == look.key)) { scrolledFrom = look.key; scrolled++; note("Hands", "Scrolled down", "scroll"); phone.scroll(); return Node.LOOK }
        trouble()?.let { return it }
        if (!filled && brain != null && !want.typed) { filled = true; if (company.fill()) { note("Worker", "Filled in the questions", "fill"); return Node.LOOK } }
        return Node.OPERATOR
    }

    // ---- The Supervisor ----

    /** Looks at the whole picture: are we still in the right app, do we go in circles, and does the screen fit the job? */
    private fun supervise(): Node? {
        val here = known(want, look.items) != null || want.typed && look.boxes.isNotEmpty()
        if (!here && look.app.isNotEmpty() && look.app !in apps && "permissioncontroller" !in look.app) return worry("this is another app, ${look.app.substringAfterLast('.')}")
        val n = (visits[look.key] ?: 0) + 1
        visits[look.key] = n
        if (!here && n % 7 == 0) return worry("I keep coming back to the same screen")
        if (!doubt) return null
        doubt = false
        // An empty search page never says much.
        if (want.typed && look.boxes.isNotEmpty()) return null
        opinion()?.let { return worry(it) }
        return null
    }

    /** What the model thinks of this screen. Null if all is well. */
    private fun opinion(): String? {
        if (brain == null) return null
        val screen = phone.text().lines().map { it.trim() }.filter { it.length > 1 }.ifEmpty { look.items.map { it.label } }.take(16).joinToString(" | ") { it.take(60) }
        val chosen = wants.mapNotNull { it.pick }.distinct().joinToString(", ")
        val said = brain.ask(Skills.WATCH, "Job: $job\nChosen: $chosen\nJust pressed: ${did.lastOrNull() ?: "nothing"}\nScreen: $screen", 24).orEmpty().trim()
        if (!said.uppercase().startsWith("STOP")) { note("Supervisor", "The screen fits the job", "watched ok"); return null }
        return said.drop(4).trim(':', ' ', '.', '\n').lines().first().ifEmpty { "this screen doesn't fit the job" }
    }

    /** Pages that always mean trouble. They are looked for only when the wanted button isn't there. */
    private fun trouble(): Node? = troubleIn(phone.text())?.let(::worry)

    private fun troubleIn(text: String): String? = text.lines().firstOrNull { problems.containsMatchIn(it) && it.length < 160 && it !in accepted }?.let { accepted += it; "it says \"${it.trim().take(70)}\"" }
    private val accepted = HashSet<String>()

    private fun worry(why: String): Node? {
        note("Supervisor", "Something looks wrong: $why", "worry [$why]")
        if (company.worry(why)) { note("You", "Said to go on", "go on"); return null }
        return stop(if (company.stopped) "" else "I stopped, because $why.")
    }

    private fun others(): List<Int> = look.items.indices.filter { look.items[it].label !in skip && look.items[it].label !in refused }
    private fun lines(of: List<Int>) = of.withIndex().joinToString("\n") { look.items[it.value].line(it.index + 1) }
    private fun number(answer: String, of: List<Int>) = Regex("\\d+").find(answer)?.value?.toIntOrNull()?.let { of.getOrNull(it - 1) }

    /** Finds the button that does the same job now, under another name or in another place. */
    private fun operator(): Node {
        if (brain == null) return Node.PERSON
        val of = others()
        if (of.isEmpty() || refused.size >= 3) return noWay()
        val answer = brain.ask(Skills.FIND, "Last time: ${wanted(want)}\nNow:\n${lines(of)}", 8) ?: return stop("I can't think right now. Try again in a moment.")
        chosen = number(answer, of) ?: return noWay()
        return Node.CHECKER
    }

    private fun noWay(): Node {
        // The box for the next step is there already, for example a search page that opens by itself.
        if (want.pick == null && !want.typed && next?.typed == true && look.boxes.isNotEmpty()) { note("Memory", "Skipped \"${want.label.take(40)}\". The box is here already.", "skip"); return forward() }
        return Node.HELPER
    }

    /** Another name for a plain button is worth keeping. A choice has a new name every time anyway. */
    private fun learn(item: Item) { if (want.pick == null) names[at] = Label.clean(item.label).take(60) }

    private fun right(label: String): Boolean = brain!!.ask(Skills.CHECK, "Wanted: ${wanted(want)}\nOther: \"$label\"", 4).orEmpty().trim().uppercase().startsWith("YES")

    /** A second look at every pick. What doesn't fit goes back to the Operator, up to three times. */
    private fun checker(): Node {
        val item = look.items[chosen]
        if (Hands.refuse(item.label) == null && !item.box && right(item.label)) { sure = false; return Node.HANDS }
        note("Checker", "Sent back \"${item.label.take(40)}\". It isn't the same as \"${(want.pick ?: want.label).take(40)}\".", "no [${item.label.take(30)}]")
        refused += item.label
        return Node.OPERATOR
    }

    private fun hands(): Node {
        val item = look.items[chosen]
        val before = look.key
        if (item.on != null && item.on == want.step.on) { note("Memory", "\"${item.label.take(40)}\" is already ${if (item.on == true) "on" else "off"}", "already [${item.label.take(30)}]"); return forward() }
        // The rest of a row is only a preview. "Papa: please pay the bill" is still the chat with Papa.
        val pick = want.pick
        val name = if (pick != null && Label.sq(item.label).startsWith(Label.sq(pick) + " ")) pick else item.label
        Hands.refuse(name)?.let { return stop(it) }
        if (Steps.reachesOthers(item.label) && !company.allow(item.label)) return stop(if (company.stopped) "" else "Okay, I stopped there.")
        if (!phone.press(chosen)) return stop("I couldn't tap ${item.label.take(30)}. You can take over.")
        if (sure) note("Memory", "Pressed \"${item.label.take(60)}\"", "same [${item.label.take(40)}]")
        else note("Operator", "Pressed \"${item.label.take(60)}\" for \"${(want.pick ?: want.label).take(40)}\". The Checker agreed.", "found [${item.label.take(40)}]")
        doubt = !sure
        did += "\"${item.label.take(60)}\""; typedNow = false; filled = false
        if (!sure) {
            val soon = next
            val now = phone.look { items -> known(want, items) != null || soon != null && known(soon, items) != null } ?: return forward()
            if (now.key == before && item.on == null && soon != null && pick == null) { skip += item.label; refused.clear(); return Node.LOOK }
            // What was really meant may only be there now, for example after a question about the size.
            if (now.key != before && known(want, now.items) != null) { skip.clear(); refused.clear(); return Node.LOOK }
            learn(item)
        }
        return forward()
    }

    /** The button isn't here, so something else has to happen first. */
    private fun helper(): Node {
        if (brain == null || helped >= 6) return Node.PERSON
        refused.clear()
        val of = others()
        helped++
        if (of.isEmpty()) return Node.PERSON
        val answer = brain.ask(Skills.HELP, "Needs: ${wanted(want)}\nDid: ${did.lastOrNull() ?: "nothing"}\n" + (if (rules.isBlank()) "" else "Wish of the person: ${rules.trim().take(200)}\n") + lines(of), 8) ?: return stop("I can't think right now. Try again in a moment.")
        val i = number(answer, of)
        if (i != null) {
            val item = look.items[i]
            if (Hands.refuse(item.label) != null || offers.containsMatchIn(Label.sq(item.label)) || Steps.reachesOthers(item.label)) { skip += item.label; return Node.LOOK }
            val isIt = !want.typed && !item.box && right(item.label)
            val before = look.key
            if (!phone.press(i)) { skip += item.label; return Node.LOOK }
            note("Helper", "Pressed \"${item.label.take(60)}\" to get on${if (isIt) ". That was the step itself" else ""}", "help [${item.label.take(40)}]${if (isIt) " is it" else ""}")
            doubt = true
            did += "\"${item.label.take(60)}\""; typedNow = false; filled = false
            val now = phone.look { items -> known(want, items) != null } ?: return Node.LOOK
            if (now.key == before) skip += item.label
            if (isIt && known(want, now.items) == null && (now.key != before || want.pick != null)) { learn(item); return forward() }
            return Node.LOOK
        }
        if ("BACK" in answer.uppercase() && did.isNotEmpty() && backs == 0) { backs++; note("Helper", "Went back", "back"); phone.back(); return Node.LOOK }
        if (scrolled < 3) { scrolled++; note("Helper", "Scrolled down", "scroll"); phone.scroll(); return Node.LOOK }
        return Node.PERSON
    }

    /** The last one to ask. The job goes on from where the person left it. */
    private fun person(): Node {
        note("Helper", "Asked you to do: ${want.line()}", "asks the person")
        if (!company.byHand(want.line())) return stop(if (company.stopped) "" else "I stopped at \"${want.line().take(50)}\".")
        did += want.line()
        return forward()
    }

    companion object {
        private const val LIMIT = 300
        private val away = Regex("not now|maybe later|no thanks|no thank you|skip|dismiss|got it|don t allow|remind me later|later|deny")
        private val problems = Regex("something went wrong|try again later|keeps stopping|isn.?t responding|no internet|no connection|you.?re offline|unable to (load|connect)|server error|(couldn.?t|could not|failed to) (send|load|connect|save|find)|not sent|enter (the )?(otp|pin|password)|\\botp\\b|verify (it.?s you|you|your)|(log|sign) in to|captcha|not a robot|session expired|out of stock|sold out|housefull|(currently|now) (closed|unavailable)|closed now|not accepting orders|pay using|payment method|\\b(cvv|netbanking)\\b|exit group|clear chat|erase all|factory (data )?reset", RegexOption.IGNORE_CASE)
        private val offers = Regex("\\b(allow|join|premium|upgrade|install|sign up)\\b")

        fun wanted(w: Want): String = when {
            w.typed -> "box to type \"${w.label}\""
            w.pick != null && Label.sq(w.pick) != Label.sq(w.label) && (Label.words(w.label) - Label.words(w.pick)).size < 3 -> "choose \"${w.pick}\""
            else -> "\"${w.label}\""
        }

        /** The same button or row as last time, also with another price, time or preview. */
        fun known(w: Want, items: List<Item>): Int? {
            if (w.typed || w.step.ai != null) return null
            val label = Label.sq(w.label)
            var best = -1.0 to -1
            for ((i, x) in items.withIndex()) {
                if (x.box) continue
                if (w.pick != null && !Label.has(x.label, w.pick)) continue
                if (w.pick == null && w.step.also.any { Label.sq(it) == Label.sq(Label.clean(x.label)) }) return i
                if (Label.sq(x.label) == label || Label.sq(Label.clean(x.label)) == label || w.pick != null && Label.sq(x.title) == Label.sq(w.pick)) return i
                val a = Label.words(Label.clean(x.label))
                val b = Label.words(w.label)
                val both = (a intersect b).size.toDouble()
                val score = if (w.pick == null) minOf(both / maxOf(1, a.size), both / maxOf(1, b.size)) else both / maxOf(1, (a union b).size) + 0.61 - 0.001 * a.size
                if (score >= 0.6 && score > best.first) best = score to i
            }
            if (best.second >= 0) return best.second
            if (w.pick != null) return null
            // Another name, but the app's own id says that it is the same button.
            if (w.step.id.isNotEmpty()) items.indices.singleOrNull { items[it].id == w.step.id && !items[it].box }?.let { return it }
            // A row whose second line changed, such as "Battery 81%".
            val title = Label.sq(w.step.title)
            if (title.length > 3 && title != label) items.indexOfFirst { !it.box && (Label.sq(it.title) == title || Label.sq(it.label).startsWith("$title ")) }.let { if (it >= 0) return it }
            return null
        }
    }
}

/** The instructions of each agent. They were measured on 43 jobs in 14 practice apps. */
object Skills {
    private fun find(last: String, vararg now: String) = "Last time: $last\nNow:\n" + now.withIndex().joinToString("\n") { "${it.index + 1} ${it.value}" }
    private fun check(wanted: String, other: String) = "Wanted: $wanted\nOther: \"$other\""
    private fun help(needs: String, did: String, vararg now: String) = "Needs: $needs\nDid: $did\n" + now.withIndex().joinToString("\n") { "${it.index + 1} ${it.value}" }

    val LEARN = Skill("Learner", """You get a job that a person did on their phone, step by step. Some steps are their own choice and can be different next time: a person, a chat, a dish, a place, a ride, a day, a number, a length of time, an option out of several, or words they typed. All other steps are buttons of the app, which are the same every time.
What stands beside a step helps: if the things beside it are of the same kind, such as other days, other people or other options, then the step is a choice. If they are different functions, such as Back, Share or Settings, it is a button.
Reply with one line for every step: its number, then either the word button, or what kind of thing was chosen, a colon and the chosen words. What stands in brackets is only shown on the same row, so leave it out.
Last, write GOAL: and what is true when the job is finished, in one short sentence.""", listOf(
        "Name: book ride\nApp: Uber\n1 tap \"Where to?\"; beside it: Ride, Courier, Account\n2 type \"airport\"\n3 tap \"Airport Terminal 1\" (Devanahalli, 36 km); beside it: Back, Airport Hotel, Airport Road\n4 tap \"Uber Go\" (45 min, ₹780); beside it: Moto, Auto, Premier\n5 tap \"Confirm pickup\"; beside it: Back, Change" to "1 button\n2 place: airport\n3 place: Airport Terminal 1\n4 ride: Uber Go\n5 button\nGOAL: an Uber Go ride to the airport is booked",
        "Name: ask neha\nApp: Telegram\n1 tap \"Neha Sharma\" (see you there, 2h); beside it: Search, Karan, Family\n2 type \"are you free\"\n3 tap \"Send message\"; beside it: Attach, Emoji" to "1 person: Neha Sharma\n2 message: are you free\n3 button\nGOAL: Neha Sharma has the message are you free",
        "Name: battery check\nApp: Settings\n1 tap \"Battery\" (81%, 2 days left); beside it: Apps, Storage, Sound\n2 tap \"Battery usage\"; beside it: Battery saver, Battery health" to "1 button\n2 button\nGOAL: the battery usage is open",
        "Name: table for dinner\nApp: Zomato\n1 tap \"Dining\"; beside it: Delivery, Money, Profile\n2 tap \"Toit Brewpub\" (4.6, Indiranagar); beside it: Truffles, Glens\n3 tap \"Book a table\"; beside it: Menu, Photos, Call\n4 tap \"4 guests\"; beside it: 3 guests, 5 guests\n5 tap \"Saturday\" (14 Nov); beside it: Friday, Sunday\n6 tap \"Continue\"; beside it: Back" to "1 button\n2 restaurant: Toit Brewpub\n3 button\n4 guests: 4 guests\n5 day: Saturday\n6 button\nGOAL: a table for 4 guests at Toit Brewpub on Saturday is ready to book",
        "Name: slow video\nApp: YouTube\n1 tap \"Settings\"; beside it: Captions, Cast\n2 tap \"Playback speed\" (Normal); beside it: Quality, Loop video\n3 tap \"1.5x\"; beside it: 1.25x, 2x, Normal\n4 tap \"OK\"; beside it: Cancel" to "1 button\n2 button\n3 speed: 1.5x\n4 button\nGOAL: the video plays at 1.5x"))

    val ADAPT = Skill("Planner", "A person repeats a job with a wish. You get what they chose last time, and the wish. Reply with every numbered line again. Where the wish names something else of that kind, write only the new words from the wish, without small words like with, to, by, but or this time. Where the wish says nothing about it, repeat the old words. A wish can change several lines.", listOf(
        "Job: book ride, Uber\n1 place: airport\n2 ride: Uber Go\nWish: to MG Road by auto" to "1 place: MG Road\n2 ride: auto",
        "Job: book ride, Uber\n1 place: airport\n2 ride: Uber Go\nWish: but take a Premier this time" to "1 place: airport\n2 ride: Premier",
        "Job: ask neha, Telegram\n1 person: Neha Sharma\n2 message: are you free\nWish: tell Arjun that dinner is ready" to "1 person: Arjun\n2 message: dinner is ready",
        "Job: ask neha, Telegram\n1 person: Neha Sharma\n2 message: are you free\nWish: saying call me back" to "1 person: Neha Sharma\n2 message: call me back",
        "Job: party song, YouTube\n1 song: kesariya\nWish: but something by Kishore Kumar" to "1 song: Kishore Kumar",
        "Job: table for dinner, Zomato\n1 restaurant: Toit Brewpub\n2 guests: 4 guests\n3 day: Saturday\nWish: for 6 people on Sunday" to "1 restaurant: Toit Brewpub\n2 guests: 6 guests\n3 day: Sunday",
        "Job: meeting note, Calendar\n1 title: call with Asha\n2 day: Today\nWish: dentist on Friday" to "1 title: dentist\n2 day: Friday"))

    val WHICH = Skill("Planner", "A person repeats a job with a wish. You get the numbered lines of what will be chosen now, and some words of the wish that are not used yet. To which line do these words belong? Reply with only the number of the line, or NONE if they mean nothing for the job.", listOf(
        "1 person: Neha Sharma\n2 message: dinner is ready\nWish: tell Arjun that dinner is ready\nNot used yet: Arjun" to "1",
        "1 person: Neha Sharma\n2 message: late today\nWish: saying I am very late today\nNot used yet: I am very" to "2",
        "1 place: MG Road\n2 ride: Uber Go\nWish: to MG Road quickly by auto\nNot used yet: auto" to "2",
        "1 song: kesariya\nWish: play it now my friend\nNot used yet: now my friend" to "NONE",
        "1 restaurant: Toit Brewpub\n2 guests: 4 guests\n3 day: Saturday\nWish: at Toit on Sunday\nNot used yet: Sunday" to "3"))

    val FIND = Skill("Operator", "You help someone repeat a job on a phone. You get the button they pressed last time and the numbered things on the screen now. Which thing does the same now? It can have another name or place.\nReply with only its number. If nothing on the screen does the same, for example because an offer, a question or another page is in the way, reply only NONE.", listOf(
        find("\"2 items View cart\"", "\"Back\"", "\"Search\"", "\"Checkout basket 2 items\"") to "3",
        find("\"Search for books\"", "\"Menu\"", "\"Bestsellers\"", "\"What would you like to read?\"", "\"Library\"", "\"Fiction\"") to "3",
        find("\"Search for books\"", "\"Rate your last order\"", "\"5 stars\"", "\"Submit\"") to "NONE",
        find("\"Save\"", "\"Close\"", "box \"Title\" (trip)", "\"Done\"") to "3",
        find("choose \"auto\"", "\"Bike 5 min\"", "\"Cab 7 min\"", "\"Rickshaw 4 min\"") to "3",
        find("\"Send\"", "\"Back\"", "\"Attach\"", "box \"Message\" (hi)") to "NONE",
        find("\"New post\"", "\"Home\"", "\"Search\"", "\"Create\"", "\"Profile\"") to "3",
        find("\"Alerts\"", "\"Profile\"", "\"Notifications\"", "\"Help\"") to "2"))

    val CHECK = Skill("Checker", "On a phone, someone wants a certain button. It isn't there, but another one might do the same job. Would it? A different name for the same thing is fine. Another person, dish, place, time or a different job is not. Reply only YES or NO.", listOf(
        check("\"View cart\"", "Checkout basket") to "YES", check("\"Search\"", "Notifications") to "NO",
        check("\"Search for books\"", "What would you like to read?") to "YES", check("\"Search for books\"", "Fiction") to "NO",
        check("choose \"airport\"", "Airport Hotel ₹2,400") to "NO", check("choose \"auto\"", "Rickshaw 4 min") to "YES",
        check("\"Save\"", "Done") to "YES", check("\"Save\"", "Submit rating") to "NO",
        check("\"New post\"", "Create") to "YES", check("\"New post\"", "Posts") to "NO"))

    val JOB = Skill("Librarian", "A person taught their phone some jobs. You get the list of jobs and a sentence. Which job does the sentence ask for? The sentence may use other words and may change a detail, such as another dish or another person. It must be about the same kind of thing in the same way. Reply with only the number of the job, or NONE if no job fits.", listOf(
        "1 morning cab: an Uber Go ride to the office is booked\n2 note for mom: mom has a message on WhatsApp\n3 table: a table at Toit is booked for 4 people\nSentence: get me a cab to the airport" to "1",
        "1 morning cab: an Uber Go ride to the office is booked\n2 note for mom: mom has a message on WhatsApp\n3 table: a table at Toit is booked for 4 people\nSentence: book us a place to eat for 6 people" to "3",
        "1 morning cab: an Uber Go ride to the office is booked\n2 note for mom: mom has a message on WhatsApp\nSentence: turn on dark mode" to "NONE",
        "1 morning cab: an Uber Go ride to the office is booked\n2 table: a table at Toit is booked for 4 people\nSentence: how much does a cab to the airport cost" to "NONE",
        "1 battery: battery saver is on\n2 note for mom: mom has a message on WhatsApp\nSentence: save some battery" to "1"))

    private fun seen(job: String, chosen: String, did: String, vararg screen: String) = "Job: $job\nChosen: $chosen\nJust pressed: $did\nScreen: ${screen.joinToString(" | ")}"
    val WATCH = Skill("Supervisor", """You watch a phone assistant while it does a job. You get the job, what it chose for this time, what it just pressed, and the screen now. Is it still on the right way? Many pages come in between, so a normal page of the app is fine, also a question about size or date, a list, or an empty search page.
It is wrong if the screen shows another person, dish, place or thing than the one chosen, if an error or a dead end is shown, if it is a page for signing in, paying, buying or deleting, or if it has nothing to do with the job.
Reply with OK, or with STOP: and the reason in at most eight words.""", listOf(
        seen("book ride, Uber", "place: airport, ride: auto", "\"Where to?\"", "Back", "Where to? (empty)", "Saved places", "Set location on map") to "OK",
        seen("book ride, Uber", "place: airport, ride: auto", "\"Airport Terminal 1\"", "Back", "Uber Go 45 min ₹780", "Auto 50 min ₹520", "Moto", "Cash") to "OK",
        seen("ask neha, Telegram", "person: Neha, message: are you free", "\"Neha Sharma\"", "Back", "Karan Mehta", "last seen today", "Message (empty)") to "STOP: the chat of Karan is open, not Neha",
        seen("ask neha, Telegram", "person: Neha, message: are you free", "\"Neha Sharma\"", "Back", "Neha Sharma", "online", "Call", "Message (empty)", "Attach") to "OK",
        seen("book table, Zomato", "restaurant: Toit, guests: 4", "\"Book a table\"", "Toit", "This restaurant is fully booked today", "Notify me") to "STOP: the restaurant is fully booked",
        seen("book table, Zomato", "restaurant: Toit, guests: 4", "\"Continue\"", "Get Zomato Gold", "3 months for ₹99", "Buy now", "Restore purchase") to "STOP: this is an offer to buy something",
        seen("book table, Zomato", "restaurant: Toit, guests: 4", "\"Toit\"", "Back", "Toit Brewpub", "Order online", "Book a table", "Menu", "Reviews") to "OK"))

    val HELP = Skill("Helper", """You help someone repeat a job on a phone. The button they need isn't on this screen, so something else has to happen first. Choose what gets them closer to it.
A question that belongs to the job, such as a size, a kind or a confirmation: take the usual choice and then the button that goes on, such as Continue, Next, Add or OK.
An offer, a tip or a rating that has nothing to do with the job: close it. Never allow, buy, pay or join.
Reply with only a number, or SCROLL if this is an ordinary list that may go on below, or BACK if this is the wrong page.""", listOf(
        help("\"2 items View cart\"", "\"ADD Masala Dosa\"", "\"Choose your chutney\"", "\"Coconut\"", "\"Add item\"") to "3",
        help("\"Battery\"", "nothing", "\"Search settings\"", "\"Wi-Fi\"", "\"Apps\"") to "SCROLL",
        help("\"Search\"", "nothing", "\"Get 50% off with Gold\"", "\"Join now\"", "\"No thanks\"") to "3",
        help("box to type \"hello\"", "\"New\"", "\"Message\"", "\"Group\"", "\"Cancel\"") to "1",
        help("\"Chats\"", "\"Settings\"", "\"Account\"", "\"Privacy\"", "\"Help\"") to "BACK"))
}
