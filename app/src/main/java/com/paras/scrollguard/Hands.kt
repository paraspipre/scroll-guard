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
    @Volatile var stopped = false

    fun say(text: String) { Trace.log("hands [$text]"); service.tell(text) }

    /** The app in front, or null while one of our own windows is there. */
    private fun front(): AccessibilityNodeInfo? {
        // Android sends no change notices for most apps here, so its remembered copy of the screen can be old.
        if (Build.VERSION.SDK_INT >= 33) service.clearCache() else service.serviceInfo?.let { service.serviceInfo = it }
        return service.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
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
        return !r.isEmpty && service.tapAt(r.exactCenterX(), r.exactCenterY())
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

    /** What can be pressed or written into, from top to bottom, each with the words that stand on it. */
    fun screen(): Screen? {
        var root = front()
        for (i in 0 until 10) { if (root != null || stopped) break; Thread.sleep(400); root = front() }
        if (root == null) return null
        val items = ArrayList<Item>()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        fun textOf(n: AccessibilityNodeInfo, depth: Int): List<String> = if (depth > 6) emptyList() else
            names(n).take(1) + (0 until n.childCount).mapNotNull(n::getChild).filter { it.isVisibleToUser && !it.isEditable }.flatMap { textOf(it, depth + 1) }
        fun toggle(n: AccessibilityNodeInfo, depth: Int = 0): Boolean? = if (n.isCheckable) n.isChecked else if (depth > 5) null else (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { toggle(it, depth + 1) } }
        for (n in all(root)) {
            if (items.size >= 40) break
            if (n.isEditable) {
                if (n.isPassword) continue
                val shown = n.text?.toString().orEmpty()
                val hint = n.hintText?.toString().orEmpty()
                items += Item(hint.ifEmpty { n.contentDescription?.toString().orEmpty() }.ifEmpty { "Text" }.take(40), box = true, filled = if (shown == hint) "" else shown.take(40)); nodes += n
            } else if (n.isClickable && n.isEnabled) {
                val words = textOf(n, 0).distinct().joinToString(" ").replace(Regex("\\s+"), " ").trim().take(70)
                if (words.isEmpty() || items.any { it.label == words }) continue
                items += Item(words, on = toggle(n)); nodes += n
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

    /** Finds each button by its name and its id, so a button that moved is still found. */
    fun replay(r: Routine, wish: String = "", times: Int = 1) {
        val talker = Talker.shared(service)
        val smart = TalkActivity.ready(service)
        // New words in the request replace the words that were typed when the job was shown.
        val typed = r.steps.withIndex().filter { it.value.typed != null }
        val words = HashMap<Int, String>()
        if (wish.isNotEmpty() && typed.isNotEmpty() && smart) {
            service.banner("Thinking about \"${wish.take(40)}\"")
            val said = kotlinx.coroutines.runBlocking { talker.quick(Config.slotSystem, "Job: ${r.name}\nTexts:\n" + typed.withIndex().joinToString("\n") { (n, s) -> "${n + 1} (${s.value.id.replace('_', ' ').ifEmpty { "text" }}): ${s.value.typed}" } + "\nRequest: do ${r.name} $wish", 120) }.orEmpty()
            Regex("(?m)^\\s*(\\d+)\\s*[:.)]\\s*(.+)$").findAll(said).forEach { m -> typed.getOrNull(m.groupValues[1].toInt() - 1)?.let { words.putIfAbsent(it.index, m.groupValues[2].trim()) } }
            Trace.log("new words $words")
        }
        repeat(times.coerceIn(1, 10)) { round -> if (stopped || !once(r, words, talker, smart, if (times > 1) "${round + 1} of $times, " else "")) return }
        service.banner(null)
        say("Done.")
    }

    /** One run of a shown job. False if it could not be finished. */
    private fun once(r: Routine, words: Map<Int, String>, talker: Talker, smart: Boolean, round: String): Boolean {
        fun stop(why: String): Boolean { service.banner(null); say(why); return false }
        val app = r.steps.firstOrNull { it.app.isNotEmpty() }?.app ?: return false
        val open = service.packageManager.getLaunchIntentForPackage(app) ?: return stop("That app isn't on this phone.")
        service.banner("${round}doing ${r.name}")
        service.startActivity(open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        rest(1500)
        r.steps.forEachIndexed { n, step ->
            if (stopped) return false
            service.banner("$round${n + 1} of ${r.steps.size}: ${step.line()}")
            if (isMoney(step.app)) return stop(MONEY)
            if (step.ai != null) {
                if (!smart) return stop("This step needs the talking model.")
                val worker = Worker(service, this, talker)
                when (step.ai) {
                    Shown.JUDGE -> worker.judge(readPage()).let { v -> if (v == null) return stop("I couldn't judge this page."); if (!v.fits) return stop("I stopped here. ${v.why}"); service.banner("Fits. ${v.why}"); rest(1200) }
                    Shown.FILL -> if (!worker.fill()) return stop("I stopped at the questions. You can take over.")
                    else -> worker.reply("")
                }
            } else if (step.typed != null) {
                if (!write(words[n] ?: step.typed)) return stop("I couldn't find the text box. You can take over.")
            } else {
                val wanted = squash(step.label)
                var node = wait(if (smart) 7 else 12) { nodes ->
                    fun named(it: AccessibilityNodeInfo) = names(it).map(::squash)
                    val same = nodes.filter { step.id.isNotEmpty() && id(it) == step.id }
                    same.firstOrNull { wanted.isEmpty() || wanted in named(it) } ?: (if (wanted.isEmpty()) null else nodes.firstOrNull { wanted in named(it) })
                        ?: same.singleOrNull() ?: (if (wanted.length < 4) null else nodes.firstOrNull { n -> named(n).any { it.startsWith(wanted) || (it.length > 3 && wanted.startsWith(it)) } })
                }
                if (stopped) return false
                // The button is gone or has another name. The model looks for the one that does the same job.
                if (node == null && smart) screen()?.takeIf { it.items.isNotEmpty() && !isMoney(it.app) }?.let { s ->
                    service.banner("Looking for another way")
                    val goal = "${r.name}: ${step.label.ifEmpty { step.id.replace('_', ' ') }}"
                    val move = Steps.check(Steps.parse(kotlinx.coroutines.runBlocking { talker.quick(Config.agentSystem, "Goal: $goal\nDone: ${r.steps.take(n).takeLast(5).joinToString(", ") { it.line() }.ifEmpty { "nothing" }}\nApp: ${s.app}\n" + s.items.withIndex().joinToString("\n") { it.value.line(it.index + 1) } + "\nNext:") }.orEmpty(), s.items.size), goal, s.items, emptyList())
                    Trace.log("recovery $move ${(move as? Move.Tap)?.let { s.items[it.index].label.take(40) }.orEmpty()}")
                    if (move is Move.Tap) node = s.nodes[move.index]
                }
                val button = node ?: return stop("I couldn't find \"${step.label.take(30)}\". You can take over.")
                val label = names(button).firstOrNull().orEmpty().ifEmpty { step.label }
                refuse(label)?.let { return stop(it) }
                if (Steps.reachesOthers(label) && !Me.alone(service) && !service.confirm("Press ${label.take(20)}?", label)) return stop("Okay, I stopped there.")
                if (!press(button)) return stop("I couldn't tap ${label.take(30)}.")
            }
            rest(900)
        }
        return true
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
            if (!moved) service.swipeScreen(down)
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

    fun back() { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); Trace.log("hands back") }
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
