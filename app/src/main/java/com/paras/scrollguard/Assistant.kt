package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.net.Uri

/** A button in an answer. It can also be chosen by voice. */
class Option(val label: String, val yes: Boolean = false, val run: () -> Reply)

/** What to say, what to open, files or [options] to choose from, [needs] to ask for, and what to do on screen [then]. */
class Reply(
    val say: String, val open: Intent? = null, val choices: List<Found> = emptyList(), val stay: Boolean = false,
    val options: List<Option> = emptyList(), val needs: List<String> = emptyList(), val then: Step? = null,
    /** The person named could not be found, so the sentence may have been read wrongly. */
    val unsure: Boolean = false,
)

/** Finds and opens things, and uses other apps when asked. It never deletes, and it checks before it sends or calls. */
class Assistant(private val context: Context) {

    fun handle(spoken: String): Reply = if (Talker.inDanger(spoken)) Reply(Talker.HELP, stay = true) else action(spoken) ?: Reply(Commands(context).run(clean(spoken)))

    /**
     * Does what was asked, or returns null if nothing was. While [talking], only clear requests count,
     * so that "find me a reason to get up early" stays part of the conversation.
     */
    fun action(spoken: String, talking: Boolean = false): Reply? {
        if (Talker.inDanger(spoken)) return null
        val t = clean(spoken)
        fun has(p: String) = Regex("\\b($p)\\b").containsMatchIn(t)
        if (t.isEmpty()) return Reply("Yes? Try: find my Aadhaar card.")
        if (has("delete|erase|remove|trash|rename|move|edit") && !has("goal") && (!talking || has("photos?|files?|videos?|pictures?|images?|documents?|folder|screenshots?|card"))) return Reply("I only find and open files. I never delete or change them.")
        reach(spoken, talking)?.let { return it }
        if (Regex("^show me more\\b").containsMatchIn(t)) return Reply(Commands(context).run(t))

        if (has("search|google|browse|find|show|open|look|play|watch|start") && Adult.text(t)) return Reply("You're not allowed to watch this.")
        web(t)?.let { return it }
        Regex("^(open|launch|start|go to|run)\\s+(.+)").find(t)?.let { m ->
            val what = m.groupValues[2].removePrefix("the ").removeSuffix(" app").trim()
            // "Start again" and "start focus" belong to the guard.
            val file = Finder.Ask.from(what).let { it.document != null || it.kind != null }
            if (!file) app(what)?.let { return it }
            if (m.groupValues[1] == "open" && (!talking || file)) return find(what)
        }
        Regex("^(find|show me|show|search|get|where is|where are|look for|i need|give me)\\s+(.+)").find(t)?.let { 
            val what = it.groupValues[2]
            if (!talking || onPhone(what)) return find(what)
            // "Find rent agreement" has no word for a file in it, so look before treating it as conversation.
            if (it.groupValues[1].let { v -> v == "find" || v == "search" || v.startsWith("where") } && !Regex("^(me|out|us|someone|something|a way)\\b").containsMatchIn(what) && Finder.allowed(context))
                find(what).let { r -> if (r.open != null || r.choices.isNotEmpty()) return r }
        }
        val ask = Finder.Ask.from(t)
        if (ask.document != null && t.split(' ').size <= 4) return find(t)
        // "Turn on dark mode" starts like a command of the guard, but is none.
        if (talking && guard.containsMatchIn(t) && !Features.on(context, Feature.FEED)) return Features.off(context, Feature.FEED)
        if (talking && guard.containsMatchIn(t)) Commands(context).run(t).let { if (!it.startsWith("I didn't get that")) return Reply(it) }
        return null
    }

    // ---- Using other apps ----

    /** Messages, calls, videos, browsers and the screen itself. */
    private fun reach(spoken: String, talking: Boolean): Reply? {
        val t = clean(spoken)
        fun jobsOff() = !Features.on(context, Feature.JOBS)
        // The wish keeps its own spelling, because it may be a message or an address. What comes after "then" is for the team.
        val own = spoken.trim().replace(Regex("^((hey|hi|ok|okay)[, ]+)?(${Regex.escape(Config.assistantName)}|pixi|pixy|picsy)\\b( ai\\b)?[, ]*", RegexOption.IGNORE_CASE), "")
        if (Runs.again.matches(Hands.squash(own))) Runs.all(context).lastOrNull { Routines.get(context, it.name) != null }?.let { r ->
            if (jobsOff()) return Features.off(context, Feature.JOBS)
            val job = Routines.get(context, r.name)!!
            return onScreen("Doing ${r.name} again${if (r.changes.isEmpty()) "" else ", ${r.changes}"}.") { replay(job, like = r.values) }
        }
        if (!Plans.more.containsMatchIn(own)) Routines.asked(own, Routines.all(context))?.let { a -> if (jobsOff()) return Features.off(context, Feature.JOBS); return onScreen("Doing ${a.routine.name}.") { replay(a.routine, a.wish, a.times) } }
        if (Plans.isOne(spoken)) return team(spoken)
        val request = Reach.parse(spoken) ?: return null
        if (Adult.text(t) && (request is Reach.Play || request is Reach.Site)) return Reply("You're not allowed to watch this.")
        return when (request) {
            is Reach.Play -> play(request)
            is Reach.Site -> Browsing(context).site(request.what, request.browser)
            is Reach.Screen -> onScreen(request.say, request.step)
            is Reach.Smart -> smart(request)
            is Reach.Jobs -> jobs(request)
            is Reach.Message, is Reach.Call -> contact(request, talking)
        }
    }

    private fun guardOff() = Reply("Turn on the guard first. I need it to use other apps.", Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun onScreen(say: String, step: Step): Reply = if (GuardService.current == null) guardOff() else Reply(say, then = step)

    /** Bigger jobs go to the team, on a page where the plan and the work can be watched. */
    private fun team(said: String): Reply = if (!TalkActivity.ready(context)) Reply("I need my talking model for that. You can download it on the first page.", stay = true) else if (!Features.on(context, Feature.JOBS)) Features.off(context, Feature.JOBS) else Reply("I'll put the team on it.", MissionActivity.open(context, said))

    private fun smart(s: Reach.Smart): Reply = when {
        !Features.on(context, Feature.JOBS) -> Features.off(context, Feature.JOBS)
        !TalkActivity.ready(context) -> Reply("I need my talking model for that. You can download it on the first page.", stay = true)
        else -> onScreen(s.say) { s.work(Worker(service, this, Talker.shared(context))) }
    }

    /** Asks once, at the start, how much the person wants to be asked later. */
    private fun jobs(j: Reach.Jobs): Reply {
        if (!Features.on(context, Feature.JOBS)) return Features.off(context, Feature.JOBS)
        if (GuardService.current == null) return guardOff()
        if (!TalkActivity.ready(context)) return Reply("I need my talking model for that. You can download it on the first page.", stay = true)
        if (Me.facts(context).isBlank()) return Reply("Tell me about yourself first, so that I answer truthfully.", Intent(context, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val name = j.site ?: Config.jobSites.entries.firstOrNull { installed(it.value.app) }?.key ?: return Reply("Which job app should I use? Say for example: on ${Config.jobSites.keys.firstOrNull().orEmpty().replaceFirstChar { it.uppercase() }}.")
        val site = Config.jobSites.getValue(name)
        val count = j.count.coerceIn(1, 10)
        fun go(alone: Boolean) = Reply("Okay. Watch me, and tap Stop any time.", then = { Worker(service, this, Talker.shared(context)).applyFor(j.role, j.place, site, count, alone) })
        return Reply("Apply to up to $count ${j.role} jobs${if (j.place.isEmpty()) "" else " in ${j.place}"} on ${site.name}? ${site.warning}".trim(),
            options = listOf(Option("Ask me before each one", yes = true) { go(false) }, Option("Send by itself") { go(true) }, Option("Cancel") { Reply("Okay, I didn't.") }))
    }

    private fun play(p: Reach.Play): Reply {
        val link = "https://www.youtube.com/results?search_query=${Uri.encode(p.what)}"
        if (p.browser != null) return Browsing(context).open("Here are the videos.", link, p.browser)
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!installed(Prefs.YOUTUBE)) return Reply("Searching YouTube for ${p.what}.", open)
        open.setPackage(Prefs.YOUTUBE)
        if (GuardService.current == null) return Reply("Here are the videos. To play one by itself, turn on the guard.", open)
        return Reply("Playing ${p.what}.", open, then = { playFirstVideo() })
    }

    private fun installed(app: String) = context.packageManager.getLaunchIntentForPackage(app) != null
    private fun whatsApp() = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull(::installed)

    private fun contact(request: Reach, talking: Boolean): Reply? {
        val spokenName = if (request is Reach.Message) request.name else (request as Reach.Call).name
        val digits = spokenName.filter { it.isDigit() || it == '+' }
        if (digits.length >= 3 && spokenName.none { it.isLetter() }) return ask(request, Person(spokenName, digits), null)
        if (!People.allowed(context)) {
            val sure = if (request is Reach.Message) request.sure else (request as Reach.Call).sure
            // In a conversation "call it a day" is no request, and without contacts there is no telling. So only clear ones ask.
            if (talking && !sure) return null
            return Reply("I need your contacts to find $spokenName. I only read them.", needs = listOf(android.Manifest.permission.READ_CONTACTS))
        }
        var name = spokenName
        var text = (request as? Reach.Message)?.text
        val loose = request is Reach.Message && request.loose
        var people = if (loose) emptyList() else People.find(context, name)
        if (loose && request is Reach.Message) {
            // "Message Rahul I'm late": the name is the longest start that is in the contacts.
            val words = spokenName.split(' ') + request.text.split(' ').filter { it.isNotEmpty() }
            for (n in minOf(3, words.size) downTo 1) {
                people = People.find(context, words.take(n).joinToString(" "), sounds = n == 1)
                if (people.isNotEmpty()) { name = words.take(n).joinToString(" "); text = words.drop(n).joinToString(" ").replace(Regex("^(that|saying|and say)\\s+", RegexOption.IGNORE_CASE), ""); break }
            }
        }
        return when {
            people.isEmpty() -> if (talking && !((request as? Reach.Message)?.sure ?: (request as Reach.Call).sure)) null else nearest(request, name, text)
            people.size == 1 -> ask(request, people[0], text)
            else -> Reply("Which one?", options = people.map { p -> Option("${p.name}, ${p.number}") { ask(request, p, text) } })
        }
    }

    /** Nobody fits, so offer the names that sound closest instead of giving up. */
    private fun nearest(request: Reach, name: String, text: String?): Reply {
        val close = People.nearest(context, name)
        if (close.isEmpty()) return Reply("I couldn't find $name in your contacts.", unsure = true)
        return Reply("I couldn't find $name. Did you mean one of these?", options = close.map { p -> Option("${p.name}, ${p.number}") { ask(request, p, text) } } + Option("Cancel") { Reply("Okay, I didn't.") }, unsure = true)
    }

    /** Turns the model's line, such as "message|Pixel|hi", into an answer. The same checks apply as for fixed patterns. */
    fun understood(line: String, said: String, jobs: Boolean = true): Reply? {
        val part = line.split('|').map { it.trim().trim('"') }
        fun arg(n: Int) = part.getOrNull(n).orEmpty()
        val t = clean(said)
        val one = arg(1)
        if (Talker.inDanger(said)) return null
        if (Adult.text(line) || Adult.text(t)) return Reply("You're not allowed to watch this.")
        /** The model must not make up a person. */
        fun named(name: String) = Hands.squash(name).split(' ').any { w -> w.length > 1 && Hands.squash(said).split(' ').any { it == w || (w.length > 3 && distance(it, w) <= 1) } }
        val told = Regex("\\b(yesterday|made|was|were|filled|applied|had|got|last (week|month|year))\\b").containsMatchIn(t)
        val answers = Regex("^(reply|respond|write back|answer (him|her|them|this))\\b").containsMatchIn(t) || !told && Regex("\\b(reply|respond|answer|write back|jawab|bol|bolo|bol do|likho|likh do|tell)\\b").containsMatchIn(t) && !Regex("^(my|the|his|her|your) ").containsMatchIn(t)
        return when (part[0].lowercase()) {
            "message" -> when {
                one.isEmpty() -> null
                // "Answer her that I will come" names nobody, so it is about the chat that is open.
                !named(one) -> if (answers && Regex("\\b(him|her|them|usko|isko|unko|inko)\\b").containsMatchIn(t)) understood("reply|${arg(2)}", said) else null
                else -> {
                    // "Whatsapp pe Pixel ko hi bhejo": the word before the verb is the text, and WhatsApp is only the place.
                    val text = arg(2).takeUnless { Regex("whats ?app", RegexOption.IGNORE_CASE).matches(it) } ?: Regex(" ko (.+?) (bhejo|bhej do|bhej|bolo|bol do|bol|likho|likh do|send karo)$", RegexOption.IGNORE_CASE).find(said.trim().trimEnd('.'))?.groupValues?.get(1).orEmpty()
                    contact(Reach.Message(one, text, sure = true, guessed = true), talking = false)
                }
            }
            "call" -> if (one.isEmpty() || !named(one)) null else contact(Reach.Call(one, Regex("whats ?app").containsMatchIn(t), sure = true, guessed = true), talking = false)
            "play" -> one.ifEmpty { null }?.let { play(Reach.Play(it, null)) }
            "search" -> one.ifEmpty { null }?.let { if (Regex("\\bvideos?\\b").containsMatchIn(t)) play(Reach.Play(it, null)) else web("search for ${it.lowercase()}") ?: web("google ${it.lowercase()}") }
            "open" -> when {
                one.isEmpty() -> null
                one.lowercase().startsWith("home") -> onScreen("Going home.") { home() }
                arg(2).lowercase() in Config.browserNames -> Browsing(context).site(one, arg(2).lowercase())
                else -> app(one) ?: Config.sites[one.lowercase()]?.let { Browsing(context).site(one, "browser") } ?: Reply("I couldn't find $one on this phone.")
            }
            "find" -> one.ifEmpty { null }?.let { find(it.lowercase()) }
            "skipad" -> onScreen("Skipping the ad.") { skipAd() }
            "scroll" -> { val down = !Regex("\\b(up|upar|uper|oopar|top)\\b").containsMatchIn(t) && "up" != one.lowercase(); onScreen("Scrolling.") { scroll(down, 1) } }
            "back" -> onScreen("Going back.") { back() }
            "home" -> onScreen("Going home.") { home() }
            "tap" -> one.ifEmpty { null }?.let { what -> onScreen("Tapping $what.") { tap(what) } }
            "type" -> one.ifEmpty { null }?.let { what -> onScreen("Typing.") { type(what) } }
            "focus" -> Reply(Commands(context).focus(Regex("\\d+").find(one)?.value?.toIntOrNull()?.let { if (Regex("hour|ghant").containsMatchIn(one.lowercase())) it * 60 else it } ?: 30))
            "do" -> (Reach.parse(said) as? Reach.Jobs)?.let(::jobs) ?: (if (jobs) byMeaning(said) { takeOver(one, arg(2).ifEmpty { said }) } else null) ?: takeOver(one, arg(2).ifEmpty { said })
            "team" -> team(said)
            // "My reply made her angry" is a story. So each of these needs its own word, and nothing told in the past counts.
            "reply" -> if (answers) smart(Reach.Smart("Let me read the chat.") { reply(one) }) else null
            "fill" -> if (told || !Regex("\\b(fill|form|bhar\\w*|details|questions?|application)\\b").containsMatchIn(t)) null else (Reach.parse("fill this form") as Reach.Smart).let(::smart)
            "judge" -> if (told || !Regex("\\b(this|ye|yeh|is|it)\\b").containsMatchIn(t)) null else (Reach.parse("judge this") as Reach.Smart).let(::smart)
            "apply" -> if (told || !Regex("\\b(apply|jobs?|naukri|roles?)\\b").containsMatchIn(t)) null else if (one.isEmpty() || Hands.squash(one) == "this") (Reach.parse("apply to this job") as Reach.Smart).let(::smart) else jobs(Reach.Jobs(one, arg(2), arg(3).lowercase().takeIf { it in Config.jobSites }, 5))
            else -> null
        }
    }

    /** Looks through the taught jobs for one that means the same, and asks before it is done. Runs off the main thread. */
    fun byMeaning(said: String, otherwise: () -> Reply): Reply? {
        val jobs = Routines.all(context).takeLast(12)
        if (jobs.isEmpty() || !Features.on(context, Feature.JOBS) || !TalkActivity.ready(context)) return null
        val answer = kotlinx.coroutines.runBlocking { Talker.shared(context).quick(Skills.JOB.system, jobs.withIndex().joinToString("\n") { (i, r) -> "${i + 1} ${r.name}: ${r.goal.ifEmpty { r.steps.lastOrNull()?.line().orEmpty() }}" } + "\nSentence: $said", 6, Skills.JOB.shots) }.orEmpty()
        val job = Regex("\\d+").find(answer)?.value?.toIntOrNull()?.let { jobs.getOrNull(it - 1) } ?: return null
        Trace.log("job by meaning [$said] -> [${job.name}]")
        return Reply("Shall I do your job \"${job.name}\" for that?", stay = true, options = listOf(
            Option("Yes", yes = true) { onScreen("Doing ${job.name}.") { replay(job, said) } }, Option("No, another way") { otherwise() }, Option("Cancel") { Reply("Okay, I didn't.") }))
    }

    /** Lets the model use an app step by step. The person watches and can stop it. */
    private fun takeOver(appName: String, goal: String): Reply {
        if (!Features.on(context, Feature.JOBS)) return Features.off(context, Feature.JOBS)
        if (GuardService.current == null) return guardOff()
        Hands.refuse(goal)?.let { return Reply(it) }
        val manager = context.packageManager
        val apps = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(manager).toString() to it.activityInfo.packageName }
        val name = bestApp(appName, apps.map { it.first }) ?: return Reply("I couldn't find $appName on this phone.")
        val app = apps.first { it.first == name }.second
        if (Hands.isMoney(app)) return Reply(Hands.MONEY)
        val open = manager.getLaunchIntentForPackage(app)
        return Reply("Okay, I'll do it. Tap Stop any time.", then = { Agent(service, this, Talker.shared(context)).run(name, open, goal) })
    }

    /** Hearing mistakes happen, and a sent message can't be taken back quietly. So it checks first unless that is switched off. */
    private fun ask(request: Reach, person: Person, text: String?): Reply {
        val message = text ?: (request as? Reach.Message)?.text.orEmpty()
        val go = { if (request is Reach.Message) message(person, message) else call(person, (request as Reach.Call).whatsApp) }
        if (request is Reach.Message && message.isEmpty()) return go()
        val guessed = (request as? Reach.Message)?.guessed ?: (request as Reach.Call).guessed
        if (!guessed && !Prefs(context).sp.getBoolean(ASK_FIRST, true)) return go()
        val question = if (request is Reach.Message) "Send \"$message\" to ${person.name}?" else "Call ${person.name}${if ((request as Reach.Call).whatsApp) " on WhatsApp" else ""}?"
        return Reply(question, options = listOf(Option(if (request is Reach.Message) "Send" else "Call", yes = true, run = go), Option("Cancel") { Reply("Okay, I didn't.") }))
    }

    private fun message(person: Person, text: String): Reply {
        val app = whatsApp() ?: return Reply("WhatsApp isn't on this phone, so I wrote a text message. Tap send if it's right.",
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${person.number.filter { it.isDigit() || it == '+' }}")).putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val link = "whatsapp://send?phone=${People.international(context, person.number)}" + if (text.isEmpty()) "" else "&text=${Uri.encode(text)}"
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (text.isEmpty()) return Reply("Opening your chat with ${person.name}.", open)
        if (GuardService.current == null) return Reply("The message is written. Tap send. With the guard on, I can do that too.", open)
        return Reply("Sending it to ${person.name}.", open, then = { sendWhatsApp(app, text) })
    }

    private fun callStep(app: String): Step = { whatsAppCall(app) }

    private fun call(person: Person, onWhatsApp: Boolean): Reply {
        val app = if (onWhatsApp) whatsApp() else null
        if (app != null) return Reply("Calling ${person.name} on WhatsApp.", Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send?phone=${People.international(context, person.number)}")).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            then = if (GuardService.current == null) null else callStep(app))
        val number = person.number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        val line = Uri.fromParts("tel", number, null)
        val direct = context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED && number.length > 4 && number.none { it == '*' || it == '#' }
        return if (direct) Reply("Calling ${person.name}.", Intent(Intent.ACTION_CALL, line).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else Reply("Tap the green button to call ${person.name}.", Intent(Intent.ACTION_DIAL, line).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val guard = Regex("^(focus|pause|resume|unpause|unlock|block|lock|close|stop focus|end focus|my goal|set (a |my )?(goal|limit)|turn (on|off)|switch (on|off)|spoilers? for)\\b|^i did \\d+|^how (much|long) .*scroll")

    private fun onPhone(what: String) = Finder.Ask.from(what).let { it.document != null || it.kind != null } ||
        Regex("\\b(photos?|pictures?|images?|videos?|files?|pdfs?|documents?|screenshots?|gallery|folder)\\b").containsMatchIn(what)

    /** "Search for X", "search X on YouTube", "google X". */
    private fun web(t: String): Reply? {
        val place = "(?:\\s+(?:in|on|from|using)\\s+(?:the\\s+)?(browser|chrome|google|internet|web|youtube|maps|play store|instagram|x|twitter|amazon|flipkart|brave|firefox|edge|opera)(?: browser)?)?"
        val m = Regex("^(?:search|google|look up|browse)\\s+(?:(?:in|on)\\s+(?:the\\s+)?(browser|chrome|google|internet|web|youtube|maps|play store|brave|firefox|edge|opera)\\s+)?(?:for\\s+)?(.+?)$place$").find(t) ?: return null
        val where = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val what = m.groupValues[2].trim()
        // "Search my photos" means this phone, not the web.
        if (where.isEmpty() && (Regex("\\b(my|gallery|photos?|videos?|files?|folder|screenshots?)\\b").containsMatchIn(what) || Finder.Ask.from(what).document != null)) return null
        if (Adult.text(what)) return Reply("You're not allowed to watch this.")
        val q = Uri.encode(what)
        val link = when (where) {
            "youtube" -> "https://www.youtube.com/results?search_query=$q"
            "maps" -> "https://www.google.com/maps/search/?api=1&query=$q"
            "play store" -> "https://play.google.com/store/search?q=$q"
            "x", "twitter" -> "https://x.com/search?q=$q"
            "amazon" -> "https://www.amazon.in/s?k=$q"
            "flipkart" -> "https://www.flipkart.com/search?q=$q"
            else -> "https://www.google.com/search?q=" + if (where == "instagram") Uri.encode("instagram $what") else q
        }
        if (where in Config.browserNames) return Browsing(context).open("Searching for $what.", link, where)
        return Reply("Searching for $what.", Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun app(what: String): Reply? {
        val manager = context.packageManager
        val apps = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(manager).toString() to it.activityInfo.packageName }
        val name = bestApp(what, apps.map { it.first }) ?: return null
        val open = manager.getLaunchIntentForPackage(apps.first { it.first == name }.second) ?: return null
        return Reply("Opening $name.", open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun find(what: String): Reply {
        if (!Features.on(context, Feature.FILES)) return Features.off(context, Feature.FILES)
        if (!Finder.allowed(context) && prefsFolder() == null)
            return Reply("Let me look at your photos first. I can only read them.", Intent(context, FilesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val finder = Finder(context)
        try {
            finder.list()
            val found = finder.search(what)
            val (read, all) = finder.progress()
            val rest = if (read < all) if (TalkModel.ready(context)) " I've read $read of $all pictures so far." else " I can only go by names and dates until you get my talking model on the first page." else ""
            if (read < all) Finder.start(context, 25)
            return when {
                found.isEmpty() -> Reply("I couldn't find ${what.removePrefix("my ")}.$rest")
                found.size == 1 || found[0].score - found[1].score >= 4 -> Reply("Here it is.", Finder.view(found[0]))
                else -> Reply("I found ${if (found.size >= 20) "many" else "${found.size}"}. Tap the one you want.$rest", choices = found.take(6))
            }
        } finally { finder.close() }
    }

    private fun prefsFolder() = Finder(context).use { it.folder }

    companion object {
        const val ASK_FIRST = "ask_first"

        fun clean(spoken: String): String {
            val name = Config.assistantName.lowercase()
            return spoken.lowercase().replace(Regex("[?!,]|\\.$"), " ").replace(Regex("\\s+"), " ").trim()
                .replace(Regex("^(hey|hi|ok|okay)?\\s*(${Regex.escape(name)}|pixi|pixy|picsy)\\b( ai\\b)?\\s*"), "")
                .replace(Regex("^(please|can you|could you|will you)\\s+(please\\s+)?"), "").replace(Regex("\\s+(please|for me)$"), "").replace(Regex("^(google|search) (karo|kar do|kardo|kijiye)\\b"), "$1").trim()
        }

        /** The app whose name is closest, allowing for small hearing mistakes. */
        fun bestApp(what: String, names: List<String>): String? {
            fun flat(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
            val w = flat(what)
            if (w.length < 2 && w != "x") return null
            names.firstOrNull { flat(it) == w }?.let { return it }
            if (w.length < 3) return null
            names.filter { flat(it).startsWith(w) }.minByOrNull { it.length }?.let { return it }
            names.filter { n -> n.lowercase().split(' ').any { flat(it) == w } }.minByOrNull { it.length }?.let { return it }
            return names.map { it to distance(flat(it), w) }.filter { it.second <= w.length / 5 }.minByOrNull { it.second }?.first
        }

        fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val next = IntArray(b.length + 1); next[0] = i
                for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                row = next
            }
            return row[b.length]
        }
    }
}
