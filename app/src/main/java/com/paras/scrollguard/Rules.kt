package com.paras.scrollguard

enum class Verdict { LEARNING, USEFUL, NEUTRAL, JUNK, RAGE, COMPARE, SPOILER, AD }

/** Instant checks. Returns null when the text needs the AI model. */
object Rules {
    private val junk = listOf(
        "prank", "gone wrong", "wait for it", "wait till the end", "try not to laugh", "part 2 in bio",
        "satisfying", "brainrot", "sigma", "meme", "memes", "roast", "thug life", "comedy", "funny",
        "fyp", "foryou", "viral dance", "aura", "link in bio", "comment karo", "follow for more"
    )
    private val rage = listOf(
        "exposed", "destroyed", "boycott", "shameful", "disgusting", "traitor", "anti-national",
        "wake up people", "they don't want you to know", "sharam karo", "gaddar", "outrage"
    )
    private val compare = listOf(
        "luxury lifestyle", "rich life", "supercar", "body goals", "dream body", "glow up", "flex",
        "net worth", "my daily income", "millionaire lifestyle", "couple goals"
    )
    private val learning = listOf(
        "tutorial", "explained", "how to", "learn", "lesson", "course", "coding", "python", "javascript",
        "machine learning", "data science", "maths", "physics", "history of", "grammar", "vocabulary",
        "interview question", "exam", "upsc", "sikhe", "samjhiye"
    )
    private val useful = listOf(
        "recipe", "workout", "exercise", "budget", "investing", "tax", "repair", "life hack", "tips",
        "review", "travel guide", "news"
    )

    private fun hits(text: String, words: List<String>) =
        words.count { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(text) }

    fun classify(item: FeedItem, topics: List<String>, spoilers: List<String>): Verdict? {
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
