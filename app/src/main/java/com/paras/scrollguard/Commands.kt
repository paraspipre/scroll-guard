package com.paras.scrollguard

import android.content.Context
import android.text.format.DateFormat
import java.time.LocalDate
import java.util.Date

// ---- Goal, focus and pause. Stored next to the other settings. ----

var Prefs.goal: String
    get() = sp.getString("goal", "").orEmpty()
    set(value) = sp.edit().putString("goal", value).apply()

var Prefs.goalMinutes: Int
    get() = sp.getInt("goal_minutes", 20)
    set(value) = sp.edit().putInt("goal_minutes", value).apply()

var Prefs.focusUntil: Long
    get() = sp.getLong("focus_until", 0L)
    set(value) = sp.edit().putLong("focus_until", value).apply()

var Prefs.pausedUntil: Long
    get() = sp.getLong("paused_until", 0L)
    set(value) = sp.edit().putLong("paused_until", value).apply()

val Prefs.isFocused: Boolean get() = System.currentTimeMillis() < focusUntil
val Prefs.isPaused: Boolean get() = System.currentTimeMillis() < pausedUntil

/** Minutes done away from the feed, told to the app by voice or widget. Starts again each day. */
private var Prefs.loggedMinutes: Int
    get() = if (sp.getString("logged_day", "") == LocalDate.now().toString()) sp.getInt("logged_minutes", 0) else 0
    set(value) = sp.edit().putString("logged_day", LocalDate.now().toString()).putInt("logged_minutes", value).apply()

fun Prefs.goalDone(recap: Recap): Int = recap.seconds(Verdict.LEARNING) / 60 + loggedMinutes

fun Prefs.goalLine(recap: Recap): String =
    if (goal.isEmpty()) "" else "$goal: ${goalDone(recap)} of $goalMinutes min today"

private val fillers = setOf("learn", "learning", "study", "practice", "more", "every", "daily", "with", "from", "about", "time", "some", "want", "goal")

/** Posts about the goal count as learning. */
fun Prefs.matchesGoal(text: String): Boolean {
    val words = goal.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 4 && it !in fillers }
    return words.any { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(text.lowercase()) }
}

/** Everything the voice popup and the widget can do. Each function returns the sentence to say back. */
class Commands(private val context: Context) {
    private val prefs = Prefs(context)

    private fun recap(): Recap {
        val store = Store(context)
        return try { store.recap() } finally { store.close() }
    }

    private fun clock(time: Long) = DateFormat.getTimeFormat(context).format(Date(time))

    fun focus(minutes: Int): String {
        val length = minutes.coerceIn(1, 720)
        val until = System.currentTimeMillis() + length * 60_000L
        // Asking again can only make focus longer.
        prefs.focusUntil = maxOf(prefs.focusUntil, until)
        prefs.pausedUntil = 0L
        return "Feeds are closed until ${clock(prefs.focusUntil)}."
    }

    fun pause(minutes: Int): String {
        val locked = maxOf(prefs.focusUntil, prefs.lockUntil(false))
        if (System.currentTimeMillis() < locked) return "Not now. Your feed is closed until ${clock(locked)}."
        prefs.pausedUntil = System.currentTimeMillis() + minutes.coerceIn(1, 60) * 60_000L
        return "Paused until ${clock(prefs.pausedUntil)}."
    }

    fun resume(): String {
        prefs.pausedUntil = 0L
        return if (prefs.isFocused) "Focus stays on until ${clock(prefs.focusUntil)}." else "Guard is on."
    }

    fun logGoal(minutes: Int): String {
        if (prefs.goal.isEmpty()) return "Set a goal first. Say, my goal is to learn Python for 30 minutes a day."
        prefs.loggedMinutes += minutes.coerceIn(1, 720)
        val done = prefs.goalDone(recap())
        return if (done >= prefs.goalMinutes) "Goal done for today. $done minutes." else "Added. $done of ${prefs.goalMinutes} minutes."
    }

    fun status(): String {
        val r = recap()
        val scrolled = (r.total - r.seconds(Verdict.LEARNING)) / 60
        val goal = if (prefs.goal.isEmpty()) "" else " Goal, ${prefs.goalLine(r)}."
        return "You scrolled $scrolled minutes today. I skipped ${r.skipped} posts.$goal"
    }

    private fun setGoal(text: String): String {
        val time = minutes(text)
        val name = text
            .replace(Regex("^.*?\\bgoal\\b( for today| today)?\\s*(is|to|of|as|for)?\\s*"), "")
            .replace(Regex("^(i want to|i need to|i will|help me to|help me|remind me to|to)\\s+"), "")
            .replace(Regex("\\b(for |of )?(\\d+)\\s*($HOUR|$MINUTE)\\b( and )?"), " ")
            .replace(Regex("\\b(a day|per day|every day|everyday|daily|each day|today|roz)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
            .replace(Regex("^(to|for|of|is) "), "").replace(Regex(" (for|of|to|and)$"), "").trim()
        if (name.length < 3) {
            if (time != null && prefs.goal.isNotEmpty()) {
                prefs.goalMinutes = time
                return "Goal changed to $time minutes a day."
            }
            return "What's the goal? Say, my goal is to learn Python for 30 minutes a day."
        }
        prefs.goal = name.replaceFirstChar { it.uppercase() }
        prefs.goalMinutes = (time ?: 20).coerceIn(1, 720)
        return "Goal set. ${prefs.goal}, ${prefs.goalMinutes} minutes a day."
    }

    /** Understands a spoken sentence. Works on simple patterns, so it answers at once. */
    fun run(spoken: String): String {
        val t = normalize(spoken)
        val time = minutes(t)
        val number = Regex("\\d+").find(t)?.value?.toIntOrNull()
        fun has(pattern: String) = Regex("\\b($pattern)\\b").containsMatchIn(t)

        if (has("how much|how long|how many|how is|how's|how am i|status|recap|kitna|kitni")) return status()
        if (has("(clear|remove|delete|cancel).*goal")) { prefs.goal = ""; return "Goal removed." }
        if (time != null && has("i did|i have done|i finished|i completed|add|log")) return logGoal(time)
        if (has("goal")) return setGoal(t)
        if (has("unlock|unblock") || has("(stop|end|cancel).*focus")) return resume()
        if (has("resume|unpause|start again|guard on")) return resume()
        if (has("pause|snooze|take a break")) return pause(time ?: 10)
        if (has("focus|block|lock|close")) return focus(time ?: 30)

        if (has("limit|after|max|maximum|only|not more than")) {
            if (number != null && has("posts?|reels?|videos?|shorts?")) {
                val posts = number.coerceIn(1, 1000)
                prefs.sp.edit().putInt(Prefs.FEED_LIMIT, posts).apply()
                return "The feed will end after $posts posts."
            }
            if (time != null) {
                val daily = time.coerceIn(1, 1000)
                prefs.sp.edit().putInt(Prefs.DAILY_MINUTES, daily).apply()
                return "After $daily minutes a day, I'll get strict."
            }
        }

        Regex("spoilers? (for|of|about) (.+)").find(t)?.let { return addWord(Prefs.SPOILERS, it.groupValues[2], "Hiding spoilers for") }
        Regex("(show me |i want |see )?more (of |about |on )?(.+)").find(t)?.let { return addWord(Prefs.TOPICS, it.groupValues[3], "I'll keep posts about") }

        val turnOff = has("turn off|switch off|disable|stop|off")
        if (turnOff || has("turn on|switch on|enable|start|on|skip")) {
            SWITCHES.firstOrNull { has(it.first) }?.let { (_, key) ->
                prefs.sp.edit().putBoolean(key, !turnOff).apply()
                return "${Prefs.TOGGLES[key]} is ${if (turnOff) "off" else "on"}."
            }
        }
        if (has("i want to|i need to|i will|help me|remind me to")) return setGoal(t)
        return "I didn't get that. Try: focus for 30 minutes, or my goal is to learn Python for 20 minutes a day."
    }

    private fun addWord(key: String, words: String, reply: String): String {
        val name = words.replace(Regex("\\b(posts?|reels?|videos?|content|please)\\b"), "").replace(Regex("\\s+"), " ").trim()
        if (name.isEmpty()) return "About what?"
        val current = prefs.sp.getString(key, "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        prefs.sp.edit().putString(key, (current + name).distinct().joinToString(", ")).apply()
        return "$reply $name."
    }

    companion object {
        /** Whether a sentence sounds like one of the commands above. Changes nothing. */
        fun knows(spoken: String): Boolean = Regex("\\b(goal|focus|pause|resume|unpause|unlock|unblock|block|lock|close|snooze|take a break|limit|max|maximum|spoilers?|more|turn (on|off)|switch (on|off)|enable|disable|stop|start|skip|status|recap|kitna|kitni|how (much|long|many)|how am i|i did|i have done|i finished|i completed|add|log|only|not more than|i want to|i need to|i will|help me|remind me to)\\b").containsMatchIn(normalize(spoken))

        private const val HOUR = "hours?|hrs?|ghanta|ghante"
        private const val MINUTE = "minutes?|mins?|minat"

        private val SWITCHES = listOf(
            "quiz|quizzes|questions?" to Prefs.QUIZ,
            "ads?|sponsored" to Prefs.SKIP_ADS,
            "rage|rage bait" to Prefs.SKIP_RAGE,
            "flex|flexing|comparison" to Prefs.SKIP_COMPARE,
            "spoilers?" to Prefs.SKIP_SPOILERS,
            "junk" to Prefs.SKIP_JUNK,
            "late night|night mode" to Prefs.LATE_NIGHT,
            "slow|slowing|delay" to Prefs.FRICTION,
            "saving|save" to Prefs.SAVE_GOOD,
        )

        private val numberWords = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
            "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40,
            "forty five" to 45, "fifty" to 50, "sixty" to 60, "ek" to 1, "das" to 10, "bees" to 20, "tees" to 30
        )

        fun normalize(spoken: String): String {
            var t = spoken.lowercase().replace('-', ' ').replace(Regex("[.,!?]"), " ").replace(Regex("\\s+"), " ").trim()
            t = t.replace(Regex("\\b(hour and a half|1\\.5 hours|dedh ghanta)\\b"), "90 minutes")
                .replace(Regex("\\b(half an hour|half hour|aadha ghanta)\\b"), "30 minutes")
                .replace(Regex("\\ban hour\\b"), "1 hour")
            numberWords.entries.sortedByDescending { it.key.length }.forEach { (word, value) ->
                t = t.replace(Regex("\\b$word\\b"), value.toString())
            }
            return t
        }

        /** Total minutes in an already normalized sentence, or null if it mentions no duration. */
        fun minutes(t: String): Int? {
            fun sum(unit: String) = Regex("(\\d{1,4})\\s*($unit)\\b").findAll(t).sumOf { it.groupValues[1].toInt() }
            val total = sum(HOUR) * 60 + sum(MINUTE)
            return total.takeIf { it > 0 }
        }
    }
}
