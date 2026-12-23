package com.paras.scrollguard

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.util.Calendar

class Prefs(private val context: Context) {
    init { Config.init(context) }

    val sp: SharedPreferences = context.getSharedPreferences("scrollguard", Context.MODE_PRIVATE)

    fun on(key: String): Boolean = sp.getBoolean(key, true)
    fun number(key: String): Int = sp.getInt(key, NUMBERS.getValue(key).second)

    private fun words(key: String): List<String> =
        sp.getString(key, "").orEmpty().lowercase().split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val topics: List<String> get() = words(TOPICS)
    val spoilers: List<String> get() = words(SPOILERS)

    /** The app now also looks at browsers and pictures, so people who agreed to an older version are asked again. */
    var consented: Boolean
        get() = sp.getInt("consent_version", 0) >= CONSENT
        set(value) = sp.edit().putInt("consent_version", if (value) CONSENT else 0).apply()

    /** The model lives in the app's own folder and goes away when the app is uninstalled. */
    val modelFile: File get() = File(context.getExternalFilesDir(null), Config.modelFile)
    val partFile: File get() = File(context.getExternalFilesDir(null), Config.modelFile + ".part")

    /** After GitHub points to a better model, the old one is removed once the new one is ready. */
    fun removeOldModels() {
        context.getExternalFilesDir(null)?.listFiles()?.filter { ".litertlm" in it.name && it != modelFile && it != partFile && !it.name.startsWith(Config.talkFile.ifEmpty { "-" }) }?.forEach { it.delete() }
    }

    fun lockUntil(learning: Boolean): Long = sp.getLong(if (learning) "lock_learn" else "lock_feed", 0L)
    fun setLock(learning: Boolean, until: Long) =
        sp.edit().putLong(if (learning) "lock_learn" else "lock_feed", until).apply()

    /** Set by "Unlock now". Visits that started earlier are forgotten, so their post count does not lock again. */
    val resetAt: Long get() = sp.getLong("reset_at", 0L)

    fun unlockAll() = sp.edit().remove("lock_learn").remove("lock_feed").remove("focus_until")
        .putLong("reset_at", System.currentTimeMillis()).apply()

    /** Shows on screen when no feed is found and keeps a report of view names. Off unless switched on. */
    var testing: Boolean
        get() = sp.getBoolean("testing", false)
        set(value) = sp.edit().putBoolean("testing", value).apply()

    var lastError: String
        get() = sp.getString("last_error", "").orEmpty()
        set(value) = sp.edit().putString("last_error", value).apply()

    val report: String get() = sp.getString("report", "").orEmpty()
    fun saveReport(value: String) { if (value != report) sp.edit().putString("report", value).apply() }

    fun isLateNight(): Boolean {
        if (!on(LATE_NIGHT)) return false
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= number(LATE_HOUR) || hour < 5
    }

    companion object {
        const val CONSENT = 2
        const val YOUTUBE = "com.google.android.youtube"
        const val INSTAGRAM = "com.instagram.android"
        const val X = "com.twitter.android"
        val APPS = linkedMapOf(YOUTUBE to "YouTube Shorts", INSTAGRAM to "Instagram", X to "X")

        const val BLOCK_ADULT = "block_adult"
        const val CHECK_PICTURES = "check_pictures"
        const val SKIP_JUNK = "skip_junk"
        const val SKIP_RAGE = "skip_rage"
        const val SKIP_COMPARE = "skip_compare"
        const val SKIP_ADS = "skip_ads"
        const val SKIP_SPOILERS = "skip_spoilers"
        const val INTENT_CHECK = "intent_check"
        const val FINITE_FEED = "finite_feed"
        const val FRICTION = "friction"
        const val LOOP_BREAKER = "loop_breaker"
        const val LATE_NIGHT = "late_night"
        const val QUIZ = "quiz"
        const val SAVE_GOOD = "save_good"

        val TOGGLES = linkedMapOf(
            BLOCK_ADULT to "Block adult content",
            CHECK_PICTURES to "Also check pictures on screen",
            SKIP_JUNK to "Skip junk",
            SKIP_RAGE to "Skip rage-bait",
            SKIP_COMPARE to "Skip flexing and body-comparison posts",
            SKIP_ADS to "Skip ads and sponsored posts",
            SKIP_SPOILERS to "Skip spoilers",
            INTENT_CHECK to "Ask why I'm here when I open an app",
            FINITE_FEED to "End the feed after a set number of posts",
            FRICTION to "Slow down each extra post",
            LOOP_BREAKER to "Interrupt long sessions",
            LATE_NIGHT to "Be stricter late at night",
            QUIZ to "Quiz me on learning posts",
            SAVE_GOOD to "Save good posts for later",
        )

        const val FEED_LIMIT = "feed_limit"
        const val LEARN_LIMIT = "learn_limit"
        const val LOOP_MINUTES = "loop_minutes"
        const val DAILY_MINUTES = "daily_minutes"
        const val LATE_HOUR = "late_hour"

        val NUMBERS = linkedMapOf(
            FEED_LIMIT to ("Posts before the feed ends" to 15),
            LEARN_LIMIT to ("Learning posts before the feed ends" to 30),
            LOOP_MINUTES to ("Minutes before I get interrupted" to 20),
            DAILY_MINUTES to ("Daily scrolling minutes before strict mode" to 30),
            LATE_HOUR to ("Late night starts at (hour, 0-23)" to 23),
        )

        const val TOPICS = "topics"
        const val SPOILERS = "spoilers"
    }
}
