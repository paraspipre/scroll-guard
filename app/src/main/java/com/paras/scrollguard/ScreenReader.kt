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
        } ?: return null
        val area = bounds(feed)
        if (area.height() < bounds(root).height() / 2) return null
        return toItem(texts(feed, area), area)
    }

    private fun readX(root: AccessibilityNodeInfo): FeedItem? {
        val byId = xPostIds.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId("${Prefs.X}:id/$id").filter { it.isVisibleToUser }
                .takeIf { it.isNotEmpty() }
        }
        val screen = bounds(root)
        val posts = byId ?: largestList(root)?.let { list ->
            (0 until list.childCount).mapNotNull { list.getChild(it) }
                .filter { it.isVisibleToUser && texts(it, screen).any { t -> xActions.containsMatchIn(t) } }
        } ?: return null
        val readingLine = screen.top + (screen.height() * 0.4f).toInt()
        val post = posts.firstOrNull { val b = bounds(it); readingLine in b.top..b.bottom } ?: return null
        val area = bounds(post)
        return toItem(texts(post, area), area)
    }

    private fun largestList(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        walk(root) { node ->
            if (node.isScrollable && node.isVisibleToUser && node.childCount > 0) {
                val b = bounds(node)
                val size = b.width() * b.height()
                // Skip sideways pagers that only wrap the timeline.
                if (size >= bestArea && node.childCount > 1) { best = node; bestArea = size }
            }
        }
        return best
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
        while (queue.isNotEmpty() && seen < 600) {
            val node = queue.removeFirst()
            seen++
            visit(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue += it }
        }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }
}
