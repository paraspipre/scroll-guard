package com.paras.scrollguard

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** [bounds] is the post's area on screen. X posts vary in height, so a skip needs to know it. */
data class FeedItem(val key: String, val text: String, val isAd: Boolean, val bounds: Rect)

/**
 * Finds the current post in each app.
 * The IDs below belong to YouTube, Instagram and X. They can change in any app update:
 * if one app stops being detected, this is the file to fix.
 */
object ScreenReader {
    private val videoFeedIds = mapOf(
        Prefs.YOUTUBE to listOf("reel_recycler", "reel_player_page_container"),
        Prefs.INSTAGRAM to listOf("clips_viewer_view_pager"),
    )
    private val xPostIds = listOf("row", "outer_layout_row_view_tweet")
    private val xActions = Regex("\\b(repost|reposts|likes?|replies|reply|views)\\b", RegexOption.IGNORE_CASE)

    private val adLabels = setOf("ad", "ads", "sponsored", "promoted", "paid partnership")
    private val counters = Regex("^[\\d.,:/\\s]+[kmb]?$", RegexOption.IGNORE_CASE)
    private val controls = Regex(
        "^(like|dislike|comment|comments|share|remix|follow|following|subscribe|subscribed|audio|more|" +
            "save|send|search|back|home|reels|shorts|play|pause|mute|unmute|camera|repost|profile)\\b.{0,25}$",
        RegexOption.IGNORE_CASE
    )
    private val progress = Regex("^(\\d+\\s*(hours?|minutes?|seconds?)[,\\s]*(of\\s*)?)+$", RegexOption.IGNORE_CASE)

    fun read(app: String, root: AccessibilityNodeInfo): FeedItem? =
        if (app == Prefs.X) readX(root) else readVideo(app, root)

    private fun readVideo(app: String, root: AccessibilityNodeInfo): FeedItem? {
        val feed = videoFeedIds[app].orEmpty().firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId("$app:id/$id").firstOrNull { it.isVisibleToUser }
        } ?: findVideoFeed(app, root) ?: return null
        val area = bounds(feed)
        if (area.height() < bounds(root).height() / 2) return null
        return toItem(texts(feed, area), area)
    }

    /** Backup for when an app renames its feed: one video-sized view with a name that belongs to Reels or Shorts. */
    private fun findVideoFeed(app: String, root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val marks = if (app == Prefs.INSTAGRAM) listOf("clips_") else listOf("reel_", "shorts_")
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

    private val tabs = mapOf(
        (Prefs.INSTAGRAM to Purpose.REPLY) to (listOf("direct_tab", "action_bar_inbox_button") to listOf("messages", "message", "direct", "messenger")),
        (Prefs.INSTAGRAM to Purpose.LOOKUP) to (listOf("search_tab") to listOf("search and explore", "search")),
        (Prefs.INSTAGRAM to Purpose.LEARN) to (listOf("clips_tab") to listOf("reels")),
        (Prefs.YOUTUBE to Purpose.LOOKUP) to (listOf("menu_item_search") to listOf("search")),
        (Prefs.YOUTUBE to Purpose.LEARN) to (emptyList<String>() to listOf("shorts")),
        (Prefs.X to Purpose.REPLY) to (listOf("dms") to listOf("direct messages", "messages", "chat")),
        (Prefs.X to Purpose.LOOKUP) to (emptyList<String>() to listOf("search and explore", "explore", "search")),
    )

    /** Taps the app's own messages, search or video button. Returns false if it is not on this screen. */
    fun open(app: String, purpose: Purpose, root: AccessibilityNodeInfo): Boolean {
        val (ids, labels) = tabs[app to purpose] ?: return false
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
            if (node.isVisibleToUser && percent >= 25) {
                val name = node.viewIdResourceName?.substringAfter("/") ?: "-"
                lines += "$name ${node.className?.toString()?.substringAfterLast(".")} $percent% scroll=${node.isScrollable}"
            }
        }
        return lines.take(60).joinToString("\n")
    }

    private fun readX(root: AccessibilityNodeInfo): FeedItem? {
        val screen = bounds(root)
        val readingLine = screen.top + (screen.height() * 0.4f).toInt()
        val byId = xPostIds.flatMap { root.findAccessibilityNodeInfosByViewId("${Prefs.X}:id/$it") }
        return nearestPost(byId, readingLine, screen)
            ?: timeline(root)?.let { list -> nearestPost((0 until list.childCount).mapNotNull { list.getChild(it) }, readingLine, screen) }
    }

    /** The post at the reading line, or the closest one. Between two posts there is still a current post. */
    private fun nearestPost(nodes: List<AccessibilityNodeInfo>, line: Int, screen: Rect): FeedItem? = nodes
        .filter { it.isVisibleToUser && texts(it, screen).any { t -> xActions.containsMatchIn(t) } }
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
        val isAd = all.any { it.trim().lowercase() in adLabels } ||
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
