package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Something to do on the screen, in another app, once Pixie's own window is out of the way. */
typealias Step = Hands.() -> Unit

/**
 * Taps, scrolls and types in the app that is open. It acts only on a request that was just made,
 * and never on delete, account or payment buttons.
 */
class Hands(val service: GuardService) {
    /** The screen it works on: 0 is the one the person sees, and any other is the hidden one. */
    @Volatile var display = 0
        private set
    /** Why a job in the background ended by itself. */
    @Volatile private var ended: String? = null
    @Volatile var stopped = false

    fun say(text: String) { Trace.log("hands [$text]"); service.tell(text) }

    /** The app in front, or null while one of our own windows is there. */
    private fun front(): AccessibilityNodeInfo? {
        // Android sends no change notices for most apps here, so its remembered copy of the screen can be old.
        if (Build.VERSION.SDK_INT >= 33) service.clearCache() else service.serviceInfo?.let { service.serviceInfo = it }
        val windows = if (display == 0) service.windows else service.windowsOnAllDisplays[display].orEmpty()
        return windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
            .maxByOrNull { it.layer }?.root?.takeIf { it.packageName != service.packageName }
    }

    private fun all(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val found = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty() && found.size < 3000) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) found += node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return found
    }

    private fun label(n: AccessibilityNodeInfo) = (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()).orEmpty().trim()
    /** Icons can carry a sign as text and the real name as a description, so both count. */
    private fun names(n: AccessibilityNodeInfo) = listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).map { it.trim() }.filter { it.isNotEmpty() }
    private fun id(n: AccessibilityNodeInfo) = n.viewIdResourceName.orEmpty().substringAfter("id/")

    /** Looks again and again until [find] succeeds, because apps need a moment to open. */
    private fun <T : Any> wait(seconds: Int, app: String? = null, find: (List<AccessibilityNodeInfo>) -> T?): T? {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end && !stopped) {
            val root = front()
            if (root != null && (app == null || root.packageName == app)) runCatching { find(all(root)) }.getOrNull()?.let { return it }
            Thread.sleep(350)
        }
        return null
    }

    private fun press(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) { if (n.isClickable && n.isEnabled) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK); n = n.parent }
        val r = Rect().also(node::getBoundsInScreen)
        return !r.isEmpty && service.tapAt(r.exactCenterX(), r.exactCenterY(), display)
    }

    // ---- WhatsApp ----

    /** The chat is open with the text already in the box. Checks both before pressing send. */
    fun sendWhatsApp(app: String, message: String): Boolean {
        val button = wait(15, app) { nodes ->
            val box = nodes.firstOrNull { id(it) == "entry" || it.isEditable } ?: return@wait null
            if (squash(box.text?.toString().orEmpty()) != squash(message)) return@wait null
            nodes.firstOrNull { id(it) == "send" } ?: nodes.firstOrNull { n -> names(n).any { it.equals("send", true) } && n.isClickable }
        }
        when {
            stopped -> Unit
            button == null -> say("I couldn't confirm the message is ready. Check it and tap send yourself.")
            press(button) -> { say("Sent."); return true }
            else -> say("I couldn't press send. Tap it yourself.")
        }
        return false
    }

    fun whatsAppCall(app: String) {
        val button = wait(12, app) { nodes -> nodes.firstOrNull { n -> names(n).any { Regex("(voice |audio )?call", RegexOption.IGNORE_CASE).matches(it) } } }
        if (button == null || !press(button)) say("I couldn't find the call button. Tap it yourself.") else say("Calling.")
    }

    // ---- YouTube ----

    fun playFirstVideo() {
        val video = wait(15, Prefs.YOUTUBE) { nodes -> nodes.firstOrNull { isVideo(it.contentDescription?.toString().orEmpty()) } }
        if (video == null || !press(video)) say("Here are the results. Tap the one you want.") else say("Playing.")
    }

    fun skipAd() {
        val button = wait(9, Prefs.YOUTUBE) { nodes -> nodes.firstOrNull { "skip_ad" in id(it) && (it.isClickable || label(it).isNotEmpty()) } ?: nodes.firstOrNull { n -> names(n).any { Regex("skip( ads?)?", RegexOption.IGNORE_CASE).matches(it) } } }
        if (button == null || !press(button)) say("I don't see a skip button.") else say("Skipped.")
    }

    // ---- For the agent ----

    class Screen(val app: String, val items: List<Item>, internal val nodes: List<AccessibilityNodeInfo>)

    fun rest(millis: Long) { val end = System.currentTimeMillis() + millis; while (System.currentTimeMillis() < end && !stopped) Thread.sleep(50) }

    /** What can be pressed or written into, from top to bottom, each with the words that stand on it. With [names], icons without words count too, by the app's own name for them. */
    fun screen(names: Boolean = false): Screen? {
        var root = front()
        for (i in 0 until 10) { if (root != null || stopped) break; Thread.sleep(400); root = front() }
        if (root == null) return null
        val items = ArrayList<Item>()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        // An icon can carry a sign such as a dot as its text, and its real name as the description.
        fun textOf(n: AccessibilityNodeInfo, depth: Int): List<String> = if (depth > 6) emptyList() else
            listOfNotNull(names(n).let { all -> all.firstOrNull { t -> t.any(Char::isLetterOrDigit) } ?: all.firstOrNull() }) + (0 until n.childCount).mapNotNull(n::getChild).filter { it.isVisibleToUser && !it.isEditable }.flatMap { textOf(it, depth + 1) }
        fun toggle(n: AccessibilityNodeInfo, depth: Int = 0): Boolean? = if (n.isCheckable) n.isChecked else if (depth > 5) null else (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { toggle(it, depth + 1) } }
        for (n in all(root)) {
            if (items.size >= 40) break
            if (n.isEditable) {
                if (n.isPassword) continue
                val shown = n.text?.toString().orEmpty()
                val hint = n.hintText?.toString().orEmpty()
                items += Item(hint.ifEmpty { n.contentDescription?.toString().orEmpty() }.ifEmpty { "Text" }.take(40), box = true, filled = if (shown == hint) "" else shown.take(40), id = id(n)); nodes += n
            } else if (n.isClickable && n.isEnabled) {
                val texts = textOf(n, 0).distinct()
                val words = texts.joinToString(" ").replace(Regex("\\s+"), " ").trim().take(70).ifEmpty { if (names) id(n).replace('_', ' ') else "" }
                if (words.isEmpty() || items.any { it.label == words }) continue
                items += Item(words, on = toggle(n), title = texts.firstOrNull()?.replace(Regex("\\s+"), " ")?.trim()?.take(70)?.ifEmpty { null } ?: words, id = id(n)); nodes += n
            }
        }
        val order = nodes.indices.sortedBy { i -> Rect().also(nodes[i]::getBoundsInScreen).let { it.top * 10_000L + it.left } }
        return Screen(root.packageName?.toString().orEmpty(), order.map { items[it] }, order.map { nodes[it] })
    }

    fun pressItem(screen: Screen, index: Int) = press(screen.nodes[index])

    fun write(text: String): Boolean {
        val box = wait(3) { nodes -> nodes.firstOrNull { it.isEditable && it.isFocused && !it.isPassword } ?: nodes.firstOrNull { it.isEditable && !it.isPassword } } ?: return false
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
    }

    // ---- Forms, pages and chats ----

    class Form(val fields: List<Field>, internal val nodes: List<List<AccessibilityNodeInfo>>)

    private fun box(n: AccessibilityNodeInfo) = Rect().also(n::getBoundsInScreen)
    private fun kind(n: AccessibilityNodeInfo) = n.className?.toString().orEmpty()
    private fun insideButton(n: AccessibilityNodeInfo): Boolean { var p: AccessibilityNodeInfo? = n; for (i in 0 until 3) { if (p == null) return false; if (p.isClickable && !p.isEditable) return true; p = p.parent }; return false }

    /** The questions on this screen. A label counts for the box below it, and choices belong to the text above them. */
    fun form(): Form? {
        val nodes = all(front() ?: return null)
        val radios = nodes.filter { "RadioButton" in kind(it) }.sortedBy { box(it).top }
        val ticks = nodes.filter { "CheckBox" in kind(it) }
        val plain = nodes.filter { !it.text.isNullOrBlank() && !it.isEditable && !it.isCheckable && "Spinner" !in kind(it) }
        fun beside(n: AccessibilityNodeInfo) = names(n).firstOrNull() ?: plain.filter { val a = box(it); val b = box(n); a.left >= b.centerX() && a.centerY() in b.top..b.bottom }.minByOrNull { box(it).left }?.text?.toString()?.trim().orEmpty()
        val choices = radios.map { beside(it) }
        val texts = plain.filter { t -> !insideButton(t) && radios.none { r -> val a = box(t); val b = box(r); a.centerY() in b.top..b.bottom } && ticks.none { r -> val a = box(t); val b = box(r); a.centerY() in b.top..b.bottom } }
        val far = service.resources.displayMetrics.heightPixels / 4
        fun above(n: AccessibilityNodeInfo): String { val b = box(n); return texts.filter { val a = box(it); a.bottom <= b.top + 12 && b.top - a.bottom < far }.maxByOrNull { box(it).bottom }?.text?.toString()?.trim().orEmpty() }
        val found = ArrayList<Triple<Int, Field, List<AccessibilityNodeInfo>>>()
        for (n in nodes) {
            if (n.isEditable && !n.isPassword) {
                val hint = n.hintText?.toString()?.trim().orEmpty()
                val usual = Regex("|your answer|answer|enter .{0,24}|type .{0,24}|text|.*\\bhere|e g .*|select|0").matches(squash(hint))
                val q = (if (!usual) hint else n.labeledBy?.text?.toString()?.trim().orEmpty().ifEmpty { above(n) }.ifEmpty { hint }).trimEnd('*', ' ')
                val now = n.text?.toString()?.trim().orEmpty().let { if (it == hint) "" else it }
                if (q.isNotEmpty() && !Regex("search.*").matches(squash(q))) found += Triple(box(n).top, Field(Field.Kind.TEXT, q.take(200), emptyList(), now), listOf(n))
            } else if ("Spinner" in kind(n)) {
                val now = names(n).firstOrNull() ?: (0 until n.childCount).mapNotNull(n::getChild).flatMap(::names).firstOrNull().orEmpty()
                val open = now.isEmpty() || Regex("(please )?(select|choose|pick)\\b.*").matches(squash(now))
                above(n).trimEnd('*', ' ').ifEmpty { now }.let { q -> if (q.isNotEmpty()) found += Triple(box(n).top, Field(Field.Kind.LIST, q.take(200), emptyList(), if (open) "" else now), listOf(n)) }
            }
        }
        radios.indices.groupBy { above(radios[it]) }.forEach { (q, group) ->
            val named = group.filter { choices[it].isNotEmpty() }
            if (q.isNotEmpty() && named.size > 1) found += Triple(box(radios[named[0]]).top, Field(Field.Kind.CHOICE, q.trimEnd('*', ' ').take(200), named.map { choices[it] }, named.firstOrNull { radios[it].isChecked }?.let { choices[it] }.orEmpty()), named.map { radios[it] })
        }
        for (n in ticks) beside(n).let { q -> if (q.isNotEmpty()) found += Triple(box(n).top, Field(Field.Kind.TICK, q.take(200), emptyList(), if (n.isChecked) "yes" else if (Honest.isPromise(q) || q.endsWith("*")) "" else "left alone"), listOf(n)) }
        found.sortBy { it.first }
        Trace.log("form fields ${found.map { "${it.second.kind}:${it.second.question.take(40)}=${if (it.second.filled.isEmpty()) "open" else "filled"}" }}")
        return Form(found.map { it.second }, found.map { it.third })
    }

    fun enter(form: Form, index: Int, answer: String): Boolean {
        val f = form.fields[index]
        val nodes = form.nodes[index]
        return when (f.kind) {
            Field.Kind.TEXT -> nodes[0].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, answer) })
            Field.Kind.CHOICE -> f.options.indexOfFirst { squash(it) == squash(answer) }.let { it >= 0 && press(nodes[it]) }
            Field.Kind.TICK -> !answer.equals("yes", true) || press(nodes[0])
            Field.Kind.LIST -> false
        }
    }

    /** Opens a drop-down list and returns what can be chosen. */
    fun openList(form: Form, index: Int): List<String> {
        if (!press(form.nodes[index][0])) return emptyList()
        rest(1100)
        return all(front() ?: return emptyList()).filter { !it.isEditable }.flatMap(::names).distinct().filterNot { Regex("(please )?(select|choose|pick)\\b.*|cancel").matches(squash(it)) }.take(25)
    }

    fun pickFromList(option: String): Boolean {
        val node = wait(3) { nodes -> nodes.firstOrNull { n -> names(n).any { squash(it) == squash(option) } } } ?: return false
        return press(node).also { rest(700) }
    }

    fun canScroll(): Boolean = front()?.let { r -> all(r).any { n -> n.isScrollable && n.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD) } } == true

    fun hasNamed(name: Regex): Boolean = front()?.let { r -> all(r).any { n -> n.isEnabled && insideButton(n) && names(n).any { name.matches(squash(it)) } } } == true

    /** Presses a button by its name or its id. The rules about deleting and paying hold here as well. */
    fun pressNamed(name: Regex, id: String?): Boolean {
        val node = all(front() ?: return false).filter { n -> n.isEnabled && ((id != null && id(n) == id) || (insideButton(n) && names(n).any { name.matches(squash(it)) })) }.let { l -> l.firstOrNull { it.isClickable } ?: l.firstOrNull() } ?: return false
        if (names(node).any { refuse(it) != null }) return false
        Trace.log("presses [${names(node).firstOrNull()}]")
        return press(node)
    }

    fun pageText(): String = front()?.let { r -> all(r).filterNot { it.isPassword }.flatMap(::names).filter { it.length > 1 }.distinct().joinToString("\n") }.orEmpty()

    /** Reads a page to its end, then goes back up to where the buttons were. */
    fun readPage(): String {
        val lines = LinkedHashSet<String>()
        var down = 0
        while (down < 5 && !stopped) {
            val before = lines.size
            lines += pageText().lines()
            if ((down > 0 && lines.size == before) || lines.sumOf { it.length } > 6000 || !canScroll()) break
            scroll(true, 1); down++
        }
        if (down > 0) scroll(false, down)
        return lines.joinToString("\n")
    }

    /** The chat on screen, oldest first. Messages on the right are the person's own. */
    fun conversation(): String {
        val root = front() ?: return ""
        if (isMoney(root.packageName?.toString().orEmpty())) return ""
        val d = service.resources.displayMetrics
        return all(root).filter { !it.isEditable && !it.text.isNullOrBlank() && it.text.length > 1 }.map { box(it) to it.text.toString().trim() }
            .filter { (b, t) -> b.top > d.heightPixels / 12 && b.bottom < d.heightPixels * 94 / 100 && !Regex("\\d{1,2}:\\d{2}( ?[ap]m)?|today|yesterday|online|typing.*|delivered|read|seen", RegexOption.IGNORE_CASE).matches(t) }
            .sortedBy { it.first.top }.takeLast(16).joinToString("\n") { (b, t) -> (if (b.left > d.widthPixels * 28 / 100 && b.right > d.widthPixels * 7 / 10) "You: " else "Them: ") + t.take(400) }
    }

    /** Pulls the notifications down, reads them and puts them back. It never touches one. */
    fun notices(): List<String> {
        notifications(); rest(1500)
        fun shade() = service.windows.filter { it.type != AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }.filter { it.packageName == "com.android.systemui" }
        val found = LinkedHashSet<String>()
        for (page in 0 until 5) {
            if (Build.VERSION.SDK_INT >= 33) service.clearCache()
            val nodes = shade().flatMap(::all)
            val before = found.size
            // Each notification is one row. Phones that name their rows differently are read by what can be swiped away.
            nodes.filter { id(it) == "expandableNotificationRow" }.ifEmpty { nodes.filter { it.isDismissable } }.forEach { found += noticesIn(it) }
            if (stopped || (page > 0 && found.size == before)) break
            val list = nodes.firstOrNull { n -> n.isScrollable && n.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD) } ?: break
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
            rest(700)
        }
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        rest(700)
        // Not every phone listens to that, and then Back closes it.
        if (Build.VERSION.SDK_INT >= 33) service.clearCache()
        if (shade().flatMap(::all).any { id(it) in setOf("expandableNotificationRow", "notification_stack_scroller") && !box(it).isEmpty }) back()
        // A single notification can be part of a longer text that was read as well.
        val texts = found.toList()
        return texts.filterIndexed { i, t -> texts.withIndex().none { (j, o) -> j != i && o.length > t.length && t in o } }.filter { it.length > 3 && MissionService.TITLE !in it }.also { Trace.log("notices ${it.size}") }
    }

    private val sign = Regex("\\d{1,3} ?(m|h|d|min|w)|\\d{1,3}|\\+\\d+|now|•|reply|mark as read|mute|archive|delete|expand|collapse", RegexOption.IGNORE_CASE)

    /** A closed group shows several notifications as lines below each other, and each one counts for itself. */
    private fun noticesIn(row: AccessibilityNodeInfo): List<String> {
        val words = all(row).filter { !it.text.isNullOrBlank() && !sign.matches(it.text.toString().trim()) }
        val titles = words.filter { id(it) == "notification_title" }
        val app = words.firstOrNull { "app_name" in id(it) || "header_text" in id(it) }?.text?.toString()?.trim()?.let { "$it: " }.orEmpty()
        if (titles.size > 1) return titles.map { t -> val at = box(t); app + (listOf(t) + words.filter { it != t && box(it).centerY() in at.top..at.bottom && id(it) != "notification_title" }).joinToString(": ") { it.text.toString().trim() }.take(220) }
        return listOf(words.map { it.text.toString().trim() }.distinct().joinToString(": ").take(220))
    }

    // ---- Repeating a job that was shown ----

    /** The eyes and fingers of the job agents. */
    private inner class Fingers : Phone {
        private var screen: Screen? = null
        private var opened = System.currentTimeMillis()
        var typed = ""

        override fun look(enough: (List<Item>) -> Boolean): Look? {
            val began = System.currentTimeMillis()
            // An app that was just opened shows a picture or an empty page for a while.
            val settle = if (began - opened < 6000) 2800L else 1500L
            var last = ""
            var since = began
            while (!stopped) {
                val now = System.currentTimeMillis()
                val s = if (front() == null) null else this@Hands.screen(names = true)
                if (s != null) {
                    screen = s
                    if (s.items.isNotEmpty() && enough(s.items)) break
                    val key = s.items.joinToString("|") { it.label }
                    if (key != last) { last = key; since = now } else if (s.items.isNotEmpty() && now - since > settle) break
                }
                if (now - began > 9000) break
                Thread.sleep(300)
            }
            return screen?.let { Look(it.app, it.items) }
        }

        override fun press(index: Int) = (screen?.let { pressItem(it, index) } == true).also { rest(750) }
        override fun write(text: String): Boolean { typed = text; return this@Hands.write(text).also { rest(700) } }
        override fun enter(): Boolean {
            val box = all(front() ?: return false).firstOrNull { it.isEditable && it.isFocused } ?: return false
            val words = squash(box.hintText?.toString().orEmpty() + " " + box.contentDescription?.toString().orEmpty() + " " + id(box).replace('_', ' '))
            if (box.isMultiLine || Regex("\\b(message|chat|reply|comment|send|compose|entry)\\b").containsMatchIn(words)) return false
            return box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id).also { rest(900) }
        }
        override fun scroll() = this@Hands.scroll(true, 1)
        override fun back() { this@Hands.back(); rest(700) }
        override fun text() = pageText()
    }

    /** Does a job that was shown once. A [wish] changes what is chosen, and the agents in [JobGraph] find their way on screens that look different. */
    fun replay(shown: Routine, wish: String = "", times: Int = 1, like: List<String>? = null): Boolean =
        try { again(shown, wish, times, like) } finally { leaveHidden() }

    private fun leaveHidden() { if (display != 0) { HiddenScreen.close(service, display); display = 0 } }

    /** Opens the app on the hidden screen if that is wanted and possible, and on the normal one otherwise. */
    private fun launch(open: android.content.Intent) {
        fun go() = service.startActivity(open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK), if (display == 0) null else android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
        if (display == 0 && HiddenScreen.on(service)) { display = HiddenScreen.open(service); if (display != 0) keepSafe() else if (!stopped) { service.tell("The hidden screen isn't ready, so I work here."); rest(1200) } }
        if (stopped) return
        go()
        rest(1500)
        if (display == 0) return
        // Some apps insist on the normal screen.
        for (i in 0 until 14) { if (stopped || front() != null) return; Thread.sleep(500) }
        Trace.log("hidden screen: the app doesn't open there")
        leaveHidden(); go(); rest(1500)
    }

    /** Nobody watches the hidden screen, so the phone's temperature and battery are checked all the time, also while a question waits. */
    private fun keepSafe() = Thread({
        while (display != 0 && !stopped) {
            Thread.sleep(1500)
            val mine = display
            val why = if (mine == 0 || stopped) null else HiddenScreen.trouble(service, mine)
            // The job may have come to the front in the meantime, and then nothing is wrong.
            if (why == null || display != mine) continue
            Trace.log("hidden screen: $why")
            ended = why
            stopped = true
            service.letGo()
            service.tell(why)
        }
    }, "hidden-watch").start()

    /** From here on the person sees it, and the job goes on in front of them. */
    private fun comeForward(app: String) {
        if (display == 0) return
        HiddenScreen.toFront(service, app)
        rest(1200)
        leaveHidden()
        rest(600)
    }

    private fun again(shown: Routine, wish: String, times: Int, like: List<String>?): Boolean {
        fun stop(why: String): Boolean { service.banner(null); if (why.isNotEmpty()) say(why); return false }
        val app = shown.steps.firstOrNull { it.app.isNotEmpty() }?.app ?: return stop("There are no steps in this job.")
        val open = service.packageManager.getLaunchIntentForPackage(app) ?: return stop("That app isn't on this phone.")
        val name = appName(app)
        val talker = Talker.shared(service)
        val brain = if (!TalkActivity.ready(service)) null else Brain { skill, question, most -> kotlinx.coroutines.runBlocking { talker.quick(skill.system, question, most, skill.shots) } }
        var job = shown
        if (job.marks == null && brain != null) {
            service.banner("Working out how this job goes")
            job = Learner.learn(job, name, brain).also { if (it.marks != null) Routines.save(service, it) }
        }
        val plan = JobPlan(job, name)
        var values = like?.takeIf { it.size == plan.choices.size } ?: plan.last
        val wish = JobPlan.tidy(wish)
        if (wish.isNotEmpty()) {
            if (brain == null) return stop("I need the talking model to change something. Without a wish I can do it like last time.")
            service.banner("Thinking about \"${wish.take(40)}\"")
            val answer = (if (plan.choices.isEmpty()) "" else brain.ask(Skills.ADAPT, plan.question(wish), 120)) ?: return stop("I can't think right now. Try again in a moment.")
            values = plan.settle(plan.read(answer, wish), wish, { People.allowed(service) && People.find(service, it, sounds = false).isNotEmpty() }) { brain.ask(Skills.WHICH, it, 6) }
            val changes = plan.changes(values)
            Trace.log("job wish [$wish] -> [$changes]")
            if (changes.isEmpty()) { if (!service.confirm("I didn't get what to change. Do it like last time?", "Do it")) return stop(if (stopped) "" else "Okay, I didn't.") }
            else { service.banner(changes.take(80)); rest(1300) }
        }
        val wants = plan.wants(values)
        repeat(times.coerceIn(1, 10)) { n ->
            if (stopped) return false
            val round = if (times > 1) "${n + 1} of $times, " else ""
            service.banner("${round}opening $name")
            launch(open)
            if (stopped) return false
            val fingers = Fingers()
            val graph = JobGraph(wants, fingers, brain, company(talker, fingers, round, app), job.rules, "${job.name}, $name")
            val began = System.currentTimeMillis()
            Runs.live = Run(job.name, values, plan.changes(values), false, "", began)
            val end = try { graph.run() } finally { Runs.live = null }
            Runs.add(service, Run(job.name, values, plan.changes(values), end.ok, if (stopped) ended ?: "You stopped it." else end.why, began, graph.log.toList()))
            Trace.log("job end ok=${end.ok} [${end.why}] new names ${graph.names}")
            if (!end.ok) {
                // On the hidden screen nobody saw where it stopped.
                if (display != 0 && !stopped && service.choose("I stopped: ${end.why}", "Show me", "Close", 60)) comeForward(app).also { service.banner(null) } else return stop(end.why)
                return false
            }
            // What was found out is kept: options nobody knew about, and new names of old buttons.
            if (plan.found.isNotEmpty() || graph.names.isNotEmpty()) { job = (Routines.get(service, job.name) ?: job).with(marks = plan.marks + plan.found).remember(graph.names); Routines.save(service, job); plan.found.clear() }
        }
        if (display != 0 && !stopped && service.choose("Done: ${job.name}${plan.changes(values).let { if (it.isEmpty()) "" else ", $it" }}.", "Show me", "Close", 60)) comeForward(app)
        service.banner(null)
        say("Done.")
        return true
    }

    fun appName(app: String) = runCatching { service.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } }.getOrDefault(app)

    private fun company(talker: Talker, fingers: Fingers, round: String, app: String) = object : Company {
        private val worker by lazy { Worker(service, this@Hands, talker) }
        override val stopped get() = this@Hands.stopped
        /** Questions that need a look at the app bring it to the person first. */
        private fun shown(why: String): Boolean {
            if (display == 0) return true
            if (!service.confirm(why, "Show me", small = true, careful = true)) return false
            comeForward(app)
            return true
        }
        override fun show(text: String) = service.banner(round + text)
        override fun allow(label: String) = Me.alone(service) || service.confirm(if (fingers.typed.isEmpty()) "Press ${label.take(20)}?" else "Press ${label.take(20)}? \"${fingers.typed.take(100)}\"", label)
        override fun wrote(entry: Entry) { Runs.live?.let { r -> Runs.live = Run(r.name, r.values, r.changes, r.ok, r.why, r.at, r.log + entry) } }
        override fun worry(why: String): Boolean = shown("This looks wrong: $why. Look at it?") && service.confirm("This looks wrong: $why. Go on anyway?", "Go on", small = true, careful = true)
        override fun byHand(what: String): Boolean = shown("I need you for one step: $what.") && service.confirm("I'm stuck at: $what. Do that step yourself, then tap Go on.", "Go on", small = true)
        override fun think(kind: String): String? {
            if (!TalkActivity.ready(service)) return "This step needs the talking model."
            when (kind) {
                Shown.JUDGE -> worker.judge(readPage()).let { v -> if (v == null) return "I couldn't judge this page."; if (!v.fits) return "I stopped here. ${v.why}"; service.banner("Fits. ${v.why}"); rest(1200) }
                Shown.FILL -> if (!worker.fill()) return "I stopped at the questions. You can take over."
                else -> worker.reply("")
            }
            return null
        }
        /** Only a real form counts: at least two open questions, and one of them wants words. */
        override fun fill(): Boolean {
            val open = form()?.fields.orEmpty().filter { it.filled.isEmpty() && it.kind != Field.Kind.TICK }
            if (open.size < 2 || open.none { it.kind == Field.Kind.TEXT } || !TalkActivity.ready(service)) return false
            return worker.fill()
        }
    }

    /** All readable text on this screen, for explaining it. */
    fun explain() {
        var root = front()
        for (i in 0 until 8) { if (root != null || stopped) break; Thread.sleep(400); root = front() }
        if (root == null) return say("I can't read this screen.")
        if (isMoney(root.packageName?.toString().orEmpty())) return say("I don't read payment apps.")
        val text = all(root).filterNot { it.isPassword }.flatMap(::names).filter { it.length > 1 }.distinct().joinToString("\n").take(5000)
        if (text.length < 20) return say("There's hardly any text here that I can read.")
        service.startActivity(android.content.Intent(service, TrialActivity::class.java).putExtra("trial", Trial.SCREEN.name).putExtra("text", text).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- Any app ----

    fun scroll(down: Boolean, times: Int) {
        repeat(times.coerceIn(1, 10)) {
            if (stopped) return
            val list = wait(2) { nodes -> nodes.filter { it.isScrollable }.maxByOrNull { n -> Rect().also(n::getBoundsInScreen).let { it.width() * it.height() } } }
            val moved = list?.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
            if (!moved) service.swipeScreen(down, display)
            Trace.log("hands scrolled down=$down")
            Thread.sleep(700)
        }
    }

    fun tap(what: String) {
        refuse(what)?.let { say(it); return }
        val wanted = squash(what)
        var no: String? = null
        val node = wait(4) { nodes ->
            val app = nodes.firstOrNull()?.packageName?.toString().orEmpty()
            if (isMoney(app)) { no = MONEY; return@wait nodes[0] }
            val named = nodes.flatMap { n -> names(n).map { n to squash(it) } }.filter { it.second.isNotEmpty() }
            val hit = named.firstOrNull { it.second == wanted } ?: named.filter { it.second.startsWith(wanted) }.minByOrNull { it.second.length }
                ?: named.filter { " $wanted " in " ${it.second} " }.minByOrNull { it.second.length } ?: return@wait null
            no = refuse(hit.second)
            // "Yes" and "OK" mean whatever the question above them says.
            if (no == null && Regex("yes|ok|okay|confirm|continue|done|proceed|allow|agree|next").matches(hit.second)) no = named.firstNotNullOfOrNull { refuse(it.second) }
            hit.first
        }
        when {
            no != null -> say(no!!)
            node == null -> say("I can't see \"$what\" here.")
            press(node) -> say("Done.")
            else -> say("I couldn't tap that.")
        }
    }

    fun type(text: String) {
        var no: String? = null
        val box = wait(4) { nodes ->
            if (isMoney(nodes.firstOrNull()?.packageName?.toString().orEmpty())) { no = MONEY; return@wait nodes[0] }
            nodes.firstOrNull { it.isEditable && it.isFocused } ?: nodes.firstOrNull { it.isEditable }
        }
        when {
            no != null -> say(no!!)
            box == null -> say("Tap a text box first.")
            box.isPassword -> say("I don't type passwords.")
            box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }) -> say("Typed.")
            else -> say("I couldn't type there.")
        }
    }

    /** Android's Back belongs to the screen the person is using, so on the hidden one it does nothing. */
    fun back() { if (display == 0) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); Trace.log("hands back") }
    fun home() { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
    fun recents() { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }
    fun notifications() { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }

    companion object {
        const val NEVER = "I never delete, block or log out of anything. Please do that yourself."
        const val MONEY = "I stay away from payments. Please do that yourself."
        private val destroys = Regex("\\b(delete|deletes|remove|erase|clear|wipe|format|reset|uninstall|discard|trash|bin|unfriend|unfollow|block|deactivate|log ?out|sign ?out|empty|hata do|mita do)\\b")
        private val pays = Regex("\\b(pay|pays|payment|buy|purchase|transfer|send money|place order|order now|checkout|check out|subscribe|upi|donate|invest|sell|withdraw|recharge|bid)\\b")

        fun squash(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        /** Why a button may not be tapped, or null if it may. */
        fun refuse(button: String): String? = squash(button).let { if (destroys.containsMatchIn(it)) NEVER else if (pays.containsMatchIn(it)) MONEY else null }
        fun isMoney(app: String) = app in Config.moneyApps || Regex("bank|upi|wallet|paisa").containsMatchIn(app.lowercase())
        /** YouTube describes a normal result as "title - 4 minutes, 3 seconds - ... - play video". */
        fun isVideo(description: String) = description.lowercase().let { d -> (d.endsWith("play video") || Regex(" - (\\d+ (hours?|minutes?|seconds?)(, )?)+ - ").containsMatchIn(d)) && !Regex("\\b(sponsored|ad)\\b").containsMatchIn(d) && !Adult.text(d) }
    }
}
