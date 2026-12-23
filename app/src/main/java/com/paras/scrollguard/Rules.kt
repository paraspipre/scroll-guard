package com.paras.scrollguard

enum class Verdict { LEARNING, USEFUL, NEUTRAL, JUNK, RAGE, COMPARE, SPOILER, AD, ADULT }

/** Instant checks. Returns null when the text needs the AI model. */
object Rules {
    private val junk get() = Config.words("junk")
    private val rage get() = Config.words("rage")
    private val compare get() = Config.words("compare")
    private val learning get() = Config.words("learning")
    private val useful get() = Config.words("useful")

    private fun hits(text: String, words: List<String>) =
        words.count { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(text) }

    fun classify(item: FeedItem, topics: List<String>, spoilers: List<String>): Verdict? {
        if (Adult.text(item.text)) return Verdict.ADULT
        if (item.isAd) return Verdict.AD
        val text = item.text.lowercase().replace("#", " ")
        if (hits(text, spoilers) > 0) return Verdict.SPOILER

        val learn = hits(text, learning)
        val good = hits(text, useful) + hits(text, topics) * 2
        val bad = listOf(
            Verdict.JUNK to hits(text, junk), Verdict.RAGE to hits(text, rage), Verdict.COMPARE to hits(text, compare)
        ).maxBy { it.second }

        // Decide instantly only when the signals agree. Mixed or empty signals go to the model.
        return when {
            bad.second >= 2 && learn + good == 0 -> bad.first
            learn >= 2 && bad.second == 0 -> Verdict.LEARNING
            good >= 2 && bad.second == 0 && learn == 0 -> Verdict.USEFUL
            else -> null
        }
    }

    /** The model often calls ordinary life "showing off". Skip for that only when a known word agrees. */
    fun confirm(verdict: Verdict, item: FeedItem): Verdict =
        if (verdict == Verdict.COMPARE && hits(item.text.lowercase().replace("#", " "), compare) == 0) Verdict.NEUTRAL else verdict

    /** Best guess when no model is available. */
    fun fallback(item: FeedItem): Verdict {
        val text = item.text.lowercase().replace("#", " ")
        val scores = listOf(
            Verdict.LEARNING to hits(text, learning), Verdict.USEFUL to hits(text, useful),
            Verdict.JUNK to hits(text, junk), Verdict.RAGE to hits(text, rage), Verdict.COMPARE to hits(text, compare)
        )
        val best = scores.maxBy { it.second }
        return if (best.second == 0) Verdict.NEUTRAL else best.first
    }
}
