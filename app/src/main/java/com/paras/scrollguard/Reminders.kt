package com.paras.scrollguard

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import android.telecom.Call
import android.telecom.CallScreeningService
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Reminders are not exact to the minute, which saves battery. */
object Reminders {
    private const val CHANNEL = "reminders"

    private fun alarm(context: Context, kind: String, at: Long) {
        val intent = PendingIntent.getBroadcast(
            context, kind.hashCode(), Intent(context, ReminderReceiver::class.java).setAction(kind),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, intent)
    }

    fun protectionInOneHour(context: Context) = alarm(context, "protection", System.currentTimeMillis() + 60 * 60_000L)

    fun nextSunday(now: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        val today = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).atTime(19, 0)
        return if (today.isAfter(now)) today else today.plusWeeks(1)
    }

    fun weekly(context: Context) =
        alarm(context, "weekly", nextSunday().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    fun notify(context: Context, id: Int, title: String, body: String, target: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
        manager.notify(id, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_pixie_small)
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, id, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "protection" -> Reminders.notify(context, 1, "Turn Play Protect back on", "If you paused it to install Pixie AI, switch scanning on again.", Intent(context, GuideActivity::class.java))
            "weekly" -> {
                if (Features.on(context, Feature.FEED)) Reminders.notify(context, 2, "Your week is ready", "See what you skipped and learned.", Intent(context, RecapActivity::class.java))
                Reminders.weekly(context)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                Reminders.weekly(context)
                if (Prefs(context).sp.getBoolean(WakeService.KEY, false) && Features.on(context, Feature.PIXIE)) WakeService.askToOpen(context)
            }
        }
    }
}

/** Android calls this for numbers that are not in the contacts. It never blocks or hears a call. */
class CallWarning : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        respondToCall(details, CallResponse.Builder().build())
        if (details.callDirection != Call.Details.DIRECTION_INCOMING || !Features.on(this, Feature.SCAM)) return
        Reminders.notify(this, 3, "Unknown caller", "Never share an OTP or PIN. Police never arrest anyone on a call. Unsure? Hang up and tap here.", Intent(this, ScamActivity::class.java))
    }
}
