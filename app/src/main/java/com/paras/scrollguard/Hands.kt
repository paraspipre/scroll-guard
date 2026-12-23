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
    fun sendWhatsApp(app: String, message: String) {
        val button = wait(15, app) { nodes ->
            val box = nodes.firstOrNull { id(it) == "entry" || it.isEditable } ?: return@wait null
            if (squash(box.text?.toString().orEmpty()) != squash(message)) return@wait null
            nodes.firstOrNull { id(it) == "send" } ?: nodes.firstOrNull { n -> names(n).any { it.equals("send", true) } && n.isClickable }
        }
        when {
            stopped -> return
            button == null -> say("I couldn't confirm the message is ready. Check it and tap send yourself.")
            press(button) -> say("Sent.")
            else -> say("I couldn't press send. Tap it yourself.")
        }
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

    // ---- Repeating a job that was shown ----

    /** Finds each button by its name and its id, so a button that moved is still found. */
    fun replay(r: Routine) {
        val app = r.steps.firstOrNull()?.app ?: return
        val open = service.packageManager.getLaunchIntentForPackage(app) ?: return say("That app isn't on this phone.")
        service.banner("Doing ${r.name}")
        service.startActivity(open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        rest(1500)
        r.steps.forEachIndexed { n, step ->
            if (stopped) return
            service.banner("${n + 1} of ${r.steps.size}: ${step.line()}")
            if (isMoney(step.app)) { service.banner(null); return say(MONEY) }
            if (step.typed != null) {
                if (!write(step.typed)) { service.banner(null); return say("I couldn't find the text box. You can take over.") }
            } else {
                val wanted = squash(step.label)
                val node = wait(12) { nodes ->
                    fun named(it: AccessibilityNodeInfo) = names(it).map(::squash)
                    val same = nodes.filter { step.id.isNotEmpty() && id(it) == step.id }
                    same.firstOrNull { wanted.isEmpty() || wanted in named(it) } ?: (if (wanted.isEmpty()) null else nodes.firstOrNull { wanted in named(it) })
                        ?: same.singleOrNull() ?: (if (wanted.length < 4) null else nodes.firstOrNull { n -> named(n).any { it.startsWith(wanted) || (it.length > 3 && wanted.startsWith(it)) } })
                }
                if (stopped) return
                if (node == null) { service.banner(null); return say("I couldn't find \"${step.label.take(30)}\". You can take over.") }
                val label = names(node).firstOrNull().orEmpty().ifEmpty { step.label }
                refuse(label)?.let { service.banner(null); return say(it) }
                if (Steps.reachesOthers(label) && !service.confirm("Press ${label.take(20)}?", label)) { service.banner(null); return say("Okay, I stopped there.") }
                if (!press(node)) { service.banner(null); return say("I couldn't tap ${label.take(30)}.") }
            }
            rest(900)
        }
        service.banner(null)
        say("Done.")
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
