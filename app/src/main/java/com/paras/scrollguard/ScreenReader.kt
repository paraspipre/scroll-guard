package com.paras.scrollguard

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** [bounds] is the post's area on screen. X posts vary in height, so a skip needs to know it. */
data class FeedItem(val key: String, val text: String, val isAd: Boolean, val bounds: Rect, val inList: Boolean = false)

/**
 * Finds the current post in each app.
 * The view names come from "screens" in remote/config.json. They can change in any app update.
 * If one app stops being detected, fix that file on GitHub and raise its revision.
 */
object ScreenReader {
    private val counters = Regex("^[\\d.,:/\\s]+[kmb]?$", RegexOption.IGNORE_CASE)
    private val controls = Regex(
        "^(like|dislike|comment|comments|share|remix|follow|following|subscribe|subscribed|audio|more|" +
            "save|send|search|back|home|reels|shorts|play|pause|mute|unmute|camera|repost|profile)\\b.{0,25}$",
        RegexOption.IGNORE_CASE
    )
    private val progress = Regex("^(\\d+\\s*(hours?|minutes?|seconds?)[,\\s]*(of\\s*)?)+$", RegexOption.IGNORE_CASE)

    fun read(app: String, root: AccessibilityNodeInfo): FeedItem? =
        when (app) {
            Prefs.X -> readX(root)
            Prefs.INSTAGRAM -> readVideo(app, root) ?: readInstagramHome(root)
            else -> readVideo(app, root)
        }

    /**
     * The Instagram home feed. One post is several rows: a header with the name, the picture, buttons and the caption.
     * A post therefore runs from one header to the next.
     */
    private fun readInstagramHome(root: AccessibilityNodeInfo): FeedItem? {
        val app = Prefs.INSTAGRAM
        val screen = bounds(root)
        val homeTab = Config.screen(app, "home_tab_ids").firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId("$app:id/$it").firstOrNull() }
        if (homeTab != null && !homeTab.isSelected && !anySelected(homeTab)) return null
        val prefixes = Config.screen(app, "home_post_prefixes")
        var parts = 0
        walk(root) { n -> if (n.isVisibleToUser && n.viewIdResourceName?.substringAfter("/").let { id -> id != null && prefixes.any { id.startsWith(it) } }) parts++ }
        if (parts < 2) return null
        val headers = Config.screen(app, "home_header_ids").flatMap { root.findAccessibilityNodeInfosByViewId("$app:id/$it") }
            .filter { it.isVisibleToUser }.map { bounds(it) }.filter { it.height() > 0 }.sortedBy { it.top }
            .fold(mutableListOf<Rect>()) { kept, r -> if (kept.isEmpty() || r.top - kept.last().top > screen.height() / 12) kept += r; kept }
        val list = timeline(root)?.let { bounds(it) } ?: screen
        val line = screen.top + (screen.height() * 0.45f).toInt()
        val top = headers.lastOrNull { it.top <= line }?.top ?: list.top
        val bottom = headers.firstOrNull { it.top > line }?.top ?: list.bottom
        if (bottom - top < screen.height() / 10) return null
        val area = Rect(list.left, top, list.right, bottom)
        val all = texts(root, area)
        // The name in the header and the picture's description stay the same while the caption scrolls into view.
        val stable = all.firstOrNull { homePicture.containsMatchIn(it) } ?: all.firstOrNull { it.trim().length in 3..40 && !controls.matches(it.trim()) }
        val item = toItem(all, area) ?: return null
        val key = stable?.filter { it.isLetter() }?.take(40).orEmpty().ifEmpty { item.key }
        return item.copy(key = "home$key", inList = true)
    }

    private val homePicture = Regex("\\b(photo|video|reel|carousel|post)s? (by|of|\\d+ of)\\b", RegexOption.IGNORE_CASE)

    private fun anySelected(node: AccessibilityNodeInfo): Boolean {
        var found = false
        walk(node) { if (it.isSelected) found = true }
        return found
    }

    /** The address bar, unless someone is typing in it. */
    fun address(browser: String, root: AccessibilityNodeInfo): String? = Config.browsers[browser].orEmpty()
        .firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId("$browser:id/$id").firstOrNull() ?: root.findAccessibilityNodeInfosByViewId(id).firstOrNull() }
        ?.takeIf { !it.isFocused }?.let { (it.text ?: it.contentDescription)?.toString() }

    /** Everything readable on screen, and separately what was typed into search boxes. */
    fun pageTexts(root: AccessibilityNodeInfo): Pair<List<String>, List<String>> {
        val all = mutableListOf<String>()
        val typed = mutableListOf<String>()
        walk(root) { n ->
            if (n.isVisibleToUser) {
                val value = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                if (value.length > 2) { all += value; if (n.isEditable && !n.isFocused) typed += value }
            }
        }
        return all to typed
    }

    /** Private messages are never checked for pictures. */
    fun isChat(root: AccessibilityNodeInfo): Boolean {
        val marks = Config.adultList("chat_id_parts")
        var chat = false
        walk(root) { n -> if (!chat && n.isVisibleToUser) n.viewIdResourceName?.substringAfter("/")?.let { id -> if (marks.any { it in id }) chat = true } }
        return chat
    }

    /** YouTube outside Shorts: what is searched for, whether a video is open, and the lowest edge of an adult item in a list. */
    class YouTubePage(val searched: String?, val playing: Boolean, val adultTop: Int?, val adultBottom: Int?)
    fun youTube(root: AccessibilityNodeInfo): YouTubePage {
        val app = Prefs.YOUTUBE
        fun find(list: String) = Config.adultList(list).firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId("$app:id/$id").firstOrNull { it.isVisibleToUser } }
        var bottom: Int? = null
        var top: Int? = null
        walk(root) { n ->
            if (n.isVisibleToUser && !n.isEditable) {
                val value = (n.text ?: n.contentDescription)?.toString().orEmpty()
                if (value.length in 3..400 && Adult.text(value)) {
                    bottom = maxOf(bottom ?: 0, bounds(n).bottom)
                    top = minOf(top ?: Int.MAX_VALUE, bounds(n).top)
                }
            }
        }
        return YouTubePage(find("search_ids")?.takeIf { !it.isFocused }?.text?.toString(), find("playing_ids") != null, top, bottom)
    }

    private fun readVideo(app: String, root: AccessibilityNodeInfo): FeedItem? {
        val feed = Config.screen(app, "feed_ids").firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId("$app:id/$id").firstOrNull { it.isVisibleToUser }
        } ?: findVideoFeed(app, root) ?: return null
        val area = bounds(feed)
        if (area.height() < bounds(root).height() / 2) return null
        return toItem(texts(feed, area), area)
    }

    /** Backup for when an app renames its feed: one video-sized view with a name that belongs to Reels or Shorts. */
    private fun findVideoFeed(app: String, root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val marks = Config.screen(app, "feed_prefixes")
        val tall = bounds(root).height() * 0.7f
        var found: AccessibilityNodeInfo? = null
        walk(root) { node ->
            if (found == null && node.isVisibleToUser && bounds(node).height() >= tall) {
                val name = node.viewIdResourceName?.substringAfter("/").orEmpty()
                if (marks.any { name.startsWith(it) }) found = node
            }
        }
        return found
    }

    /** Taps the app's own messages, search or video button. Returns false if it is not on this screen. */
    fun open(app: String, purpose: Purpose, root: AccessibilityNodeInfo): Boolean {
        val (ids, labels) = Config.tab(app, purpose) ?: return false
        val byId = mutableListOf<AccessibilityNodeInfo>()
        val byLabel = mutableListOf<AccessibilityNodeInfo>()
        walk(root) { node ->
            if (node.isVisibleToUser) {
                if (node.viewIdResourceName?.substringAfter("/") in ids) byId += node
                val label = (node.contentDescription ?: node.text)?.toString()?.trim()?.lowercase().orEmpty()
                if (label.length < 40 && labels.any { label == it || label.startsWith("$it,") || label.startsWith("$it ") }) byLabel += node
            }
        }
        // Reels and Shorts sit in the bottom bar. The same word can also be a heading higher up.
        val ordered = byId + if (purpose == Purpose.LEARN) byLabel.sortedByDescending { bounds(it).top } else byLabel
        return ordered.any { start ->
            var node: AccessibilityNodeInfo? = start
            var steps = 0
            while (node != null && !node.isClickable && steps < 4) { node = node.parent; steps++ }
            node?.isClickable == true && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    /** Names and sizes of the views on screen, for fixing detection. Contains no text from the screen. */
    fun report(root: AccessibilityNodeInfo): String {
        val screen = bounds(root).height().coerceAtLeast(1)
        val lines = linkedSetOf<String>()
        walk(root) { node ->
            val percent = bounds(node).height() * 100 / screen
            if (node.isVisibleToUser && (percent >= 25 || node.viewIdResourceName != null)) {
                val name = node.viewIdResourceName?.substringAfter("/") ?: "-"
                lines += "$name ${node.className?.toString()?.substringAfterLast(".")} $percent% scroll=${node.isScrollable}"
            }
        }
        return lines.take(90).joinToString("\n")
    }

    private fun readX(root: AccessibilityNodeInfo): FeedItem? {
        val screen = bounds(root)
        val readingLine = screen.top + (screen.height() * 0.4f).toInt()
        val byId = Config.screen(Prefs.X, "feed_ids").flatMap { root.findAccessibilityNodeInfosByViewId("${Prefs.X}:id/$it") }
        return nearestPost(byId, readingLine, screen)
            ?: timeline(root)?.let { list -> nearestPost((0 until list.childCount).mapNotNull { list.getChild(it) }, readingLine, screen) }
    }

    private fun isPostText(text: String): Boolean {
        val words = text.lowercase().split(Regex("[^\\p{L}]+"))
        return Config.screen(Prefs.X, "post_words").any { it in words }
    }

    /** The post at the reading line, or the closest one. Between two posts there is still a current post. */
    private fun nearestPost(nodes: List<AccessibilityNodeInfo>, line: Int, screen: Rect): FeedItem? = nodes
        .filter { it.isVisibleToUser && texts(it, screen).any { t -> isPostText(t) } }
        .sortedBy { val b = bounds(it); if (line in b.top..b.bottom) 0 else minOf(kotlin.math.abs(b.top - line), kotlin.math.abs(b.bottom - line)) }
        .firstNotNullOfOrNull { val area = bounds(it); toItem(texts(it, area), area) }

    /** The innermost scrolling list that fills a good part of the screen. Outer ones only switch between tabs. */
    private fun timeline(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val screen = bounds(root)
        var found: AccessibilityNodeInfo? = null
        walk(root) { node ->
            if (node.isScrollable && node.isVisibleToUser && node.childCount > 0) {
                val b = bounds(node)
                if (b.width() >= screen.width() * 0.8f && b.height() >= screen.height() * 0.4f) found = node
            }
        }
        return found
    }

    private fun toItem(all: List<String>, area: Rect): FeedItem? {
        val ads = Config.words("ad_labels")
        val isAd = all.any { it.trim().lowercase() in ads } ||
            all.any { it.trim().endsWith("Promoted") || it.trim().endsWith(" Ad.") }
        val useful = all.map { it.trim() }
            .filter { it.length > 2 && !counters.matches(it) && !controls.matches(it) && !progress.matches(it) }
            .distinct()
        if (useful.isEmpty()) return null
        // Digits change while watching (likes, time), so they are left out of the identity.
        val key = useful.maxBy { it.length }.filter { it.isLetter() }.take(40)
        if (key.isEmpty()) return null
        return FeedItem(key, useful.sortedByDescending { it.length }.take(6).joinToString(" | "), isAd, area)
    }

    /** Text whose centre is inside [area], so a neighbouring post is not mixed in. */
    private fun texts(node: AccessibilityNodeInfo, area: Rect): List<String> {
        val out = mutableListOf<String>()
        walk(node) { n ->
            if (n.isVisibleToUser) {
                val b = bounds(n)
                if (area.contains(b.centerX(), b.centerY())) {
                    n.text?.let { out += it.toString() }
                    n.contentDescription?.let { out += it.toString() }
                }
            }
        }
        return out
    }

    private fun walk(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Unit) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue += root
        var seen = 0
        while (queue.isNotEmpty() && seen < 1500) {
            val node = queue.removeFirst()
            seen++
            visit(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue += it }
        }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }
}
