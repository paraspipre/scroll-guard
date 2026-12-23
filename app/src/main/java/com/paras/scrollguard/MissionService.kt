package com.paras.scrollguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Keeps the team working while the person uses other apps, and shows what it is doing. */
class MissionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { Crew.stop(); stopSelf(); return START_NOT_STICKY }
        val note = note(this)
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, note) }.onFailure { Trace.log("mission service ${it.javaClass.simpleName}"); stopSelf() }
        running = true
        if (Crew.now?.stage.let { it == Stage.DONE || it == Stage.STOPPED }) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { Crew.stop(); stopSelf() }
    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        private const val ID = 31
        private const val STOP = "stop"
        private const val CHANNEL = "missions"
        const val TITLE = "Pixie's team"
        @Volatile private var running = false

        private fun note(context: Context): Notification {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Missions at work", NotificationManager.IMPORTANCE_LOW))
            val steps = Crew.now?.steps.orEmpty()
            val at = steps.indexOfFirst { it.state == Progress.State.WORKING }
            val text = if (at < 0) "Making a plan" else (if (steps.size > 1) "${at + 1} of ${steps.size}: " else "") + steps[at].let { it.note.ifEmpty { it.duty.line() } }
            return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_pixie_small).setContentTitle(TITLE).setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true)
                .setContentIntent(PendingIntent.getActivity(context, ID, Intent(context, MissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
                .addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(context, ID, Intent(context, MissionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
                .build()
        }

        fun start(context: Context) { runCatching { context.startForegroundService(Intent(context, MissionService::class.java)) }.onFailure { Trace.log("mission service refused ${it.javaClass.simpleName}") } }
        fun show(context: Context) { if (running) context.getSystemService(NotificationManager::class.java).let { if (it.areNotificationsEnabled()) it.notify(ID, note(context)) } }
        fun stop(context: Context) { if (running) context.stopService(Intent(context, MissionService::class.java)) }
    }
}
