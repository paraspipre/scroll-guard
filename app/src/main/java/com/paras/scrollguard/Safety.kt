package com.paras.scrollguard

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager

/** Protects the phone. When any limit is reached the AI model rests and simple keyword rules take over. */
class Safety(private val context: Context, private val file: String = Config.modelFile, private val needs: Long = Config.modelBytes * 2, private val asked: Boolean = false) {
    private val prefs = Prefs(context)
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val activity = context.getSystemService(ActivityManager::class.java)

    /** Why the model should not run now, or null if it may. */
    fun restReason(loading: Boolean): String? {
        // Many phones report "moderate" while they feel normal, for example just after a long download. That only stops
        // work in the background. A talk that someone [asked] for goes on, while Android slows the chip by itself,
        // until Android reports a critical temperature.
        val heat = power.currentThermalStatus
        if (heat >= if (asked) PowerManager.THERMAL_STATUS_CRITICAL else PowerManager.THERMAL_STATUS_MODERATE) return if (asked) "Your phone reports that it's overheating" else "The phone is warm"
        if (!asked && power.isPowerSaveMode) return "Battery saver is on"
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level in 1..14 && !battery.isCharging) return "Battery is below 15%"
        val memory = ActivityManager.MemoryInfo().also { activity.getMemoryInfo(it) }
        if (memory.lowMemory) return "Memory is low"
        if (loading && memory.availMem < needs + memory.threshold) return "Not enough free memory"
        return null
    }

    /** Why work that nobody watches should end, or null if it may go on. Stricter than for something the person looks at. */
    fun background(): String? {
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "Your phone is getting hot"
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level in 1..14 && !battery.isCharging) "Battery is below 15%" else null
    }

    // A crash inside the model library would end the whole app. So a note is saved before each start and
    // removed after it. A note still there next time means that this way of starting crashed, and it is not used again.
    private fun key(backend: String) = "crashed_${file}_$backend"
    fun crashedBefore(backend: String): Boolean = prefs.sp.getBoolean(key(backend), false)
    fun beforeStart(backend: String) { prefs.sp.edit().putBoolean(key(backend), true).commit() }
    fun afterStart(backend: String) { prefs.sp.edit().remove(key(backend)).commit() }
    // Started, but gave no usable answer on this phone. Checked again after the app is updated.
    private fun uselessKey(backend: String) =
        "useless_${file}_${backend}_${context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode}"
    fun useless(backend: String): Boolean = backend != "CPU" && prefs.sp.getBoolean(uselessKey(backend), false)
    fun rememberUseless(backend: String) = prefs.sp.edit().putBoolean(uselessKey(backend), true).apply()

    fun forgetCrashes() {
        prefs.sp.edit().apply { prefs.sp.all.keys.filter { it.startsWith("crashed_") }.forEach { remove(it) } }.apply()
    }

    companion object {
        /** Kept free after the model download, so the phone never fills up. */
        const val SPARE_BYTES = 500_000_000L
    }
}
