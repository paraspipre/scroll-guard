package com.paras.scrollguard

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.Window
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import androidx.activity.ComponentActivity

/** Opens when someone long-presses the widget and taps the edit icon. */
class WidgetSetupActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(Activity.RESULT_CANCELED, result)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        val choices = WidgetChoices(this, id)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply {
            setBackgroundColor(Ui.BACKGROUND)
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        page.addView(Ui.text(this, "Edit widget", 30f, bold = true))

        fun picker(label: String, options: List<String>, selected: Int): Spinner {
            page.addView(Ui.text(this, label, 14f, Ui.MUTED), Ui.full(this, 20))
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@WidgetSetupActivity, android.R.layout.simple_spinner_dropdown_item, options)
                setSelection(selected)
                background = Ui.shape(this@WidgetSetupActivity, Ui.CARD, 16)
                setPopupBackgroundDrawable(Ui.shape(this@WidgetSetupActivity, Ui.RAISED, 16))
                page.addView(this, Ui.full(this@WidgetSetupActivity, 6))
            }
        }

        val line = picker("Show", WidgetLine.entries.map { it.label }, choices.line.ordinal)
        val buttons = (0..2).map { slot ->
            picker("Button ${slot + 1}", WidgetButton.entries.map { it.label }, choices.button(slot).ordinal)
        }
        page.addView(Ui.button(this, "Save", primary = true) {
                choices.line = WidgetLine.entries[line.selectedItemPosition]
                buttons.forEachIndexed { slot, spinner ->
                    choices.setButton(slot, WidgetButton.entries[spinner.selectedItemPosition])
                }
                GuardWidget.refresh(this@WidgetSetupActivity)
                setResult(Activity.RESULT_OK, result)
                finish()
        }, Ui.full(this, 28))
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(page) })
    }
}
