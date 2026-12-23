package com.paras.scrollguard

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

enum class WidgetButton(val label: String) {
    TALK("Talk"),
    FOCUS_30("Focus 30 min"),
    FOCUS_60("Focus 1 hour"),
    LOG_10("+10 min goal"),
    PAUSE_10("Pause 10 min"),
    RESUME("Resume"),
    NONE("Empty"),
}

enum class WidgetLine(val label: String) {
    GOAL("Goal progress"),
    SCROLLED("Time scrolled today"),
    SKIPPED("Posts skipped today"),
}

/** What one widget on the home screen shows. Each widget has its own choices. */
class WidgetChoices(context: Context, private val id: Int) {
    private val sp = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    var line: WidgetLine
        get() = WidgetLine.entries.firstOrNull { it.name == sp.getString("$id-line", null) } ?: WidgetLine.GOAL
        set(value) = sp.edit().putString("$id-line", value.name).apply()

    fun button(slot: Int): WidgetButton =
        WidgetButton.entries.firstOrNull { it.name == sp.getString("$id-$slot", null) } ?: DEFAULTS[slot]

    fun setButton(slot: Int, value: WidgetButton) = sp.edit().putString("$id-$slot", value.name).apply()

    fun delete() = sp.edit().remove("$id-line").remove("$id-0").remove("$id-1").remove("$id-2").apply()

    companion object {
        val DEFAULTS = listOf(WidgetButton.TALK, WidgetButton.FOCUS_30, WidgetButton.LOG_10)
    }
}

class GuardWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, manager, ids)

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { WidgetChoices(context, it).delete() }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_TAP) return
        val button = WidgetButton.entries.firstOrNull { it.name == intent.getStringExtra("button") } ?: return
        val commands = Commands(context)
        val answer = when (button) {
            WidgetButton.FOCUS_30 -> commands.focus(30)
            WidgetButton.FOCUS_60 -> commands.focus(60)
            WidgetButton.LOG_10 -> commands.logGoal(10)
            WidgetButton.PAUSE_10 -> commands.pause(10)
            WidgetButton.RESUME -> commands.resume()
            WidgetButton.TALK, WidgetButton.NONE -> return
        }
        Toast.makeText(context, answer, Toast.LENGTH_LONG).show()
        refresh(context)
    }

    companion object {
        private const val ACTION_TAP = "com.paras.scrollguard.WIDGET_TAP"
        private val slots = listOf(R.id.widget_button_0, R.id.widget_button_1, R.id.widget_button_2)

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            draw(context, manager, manager.getAppWidgetIds(ComponentName(context, GuardWidget::class.java)))
        }

        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val prefs = Prefs(context)
            val store = Store(context)
            val recap = try { store.recap() } finally { store.close() }
            ids.forEach { id ->
                val choices = WidgetChoices(context, id)
                val views = RemoteViews(context.packageName, R.layout.widget)
                views.setTextViewText(R.id.widget_line, when (choices.line) {
                    WidgetLine.GOAL -> prefs.goalLine(recap).ifEmpty { "No goal yet. Tap Talk and say one." }
                    WidgetLine.SCROLLED -> "Scrolled ${(recap.total - recap.seconds(Verdict.LEARNING)) / 60} min today"
                    WidgetLine.SKIPPED -> "${recap.skipped} posts skipped today"
                })
                views.setTextViewText(R.id.widget_state, when {
                    prefs.isFocused -> "Focus is on"
                    prefs.isPaused -> "Paused"
                    else -> "ScrollGuard"
                })
                views.setOnClickPendingIntent(R.id.widget_line, PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                ))
                slots.forEachIndexed { slot, view ->
                    val button = choices.button(slot)
                    views.setViewVisibility(view, if (button == WidgetButton.NONE) View.GONE else View.VISIBLE)
                    views.setTextViewText(view, button.label)
                    views.setOnClickPendingIntent(view, tap(context, id * 10 + slot, button))
                }
                manager.updateAppWidget(id, views)
            }
        }

        private fun tap(context: Context, code: Int, button: WidgetButton): PendingIntent {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            if (button == WidgetButton.TALK) {
                val intent = Intent(context, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return PendingIntent.getActivity(context, code, intent, flags)
            }
            val intent = Intent(context, GuardWidget::class.java).setAction(ACTION_TAP).putExtra("button", button.name)
            return PendingIntent.getBroadcast(context, code, intent, flags)
        }
    }
}
