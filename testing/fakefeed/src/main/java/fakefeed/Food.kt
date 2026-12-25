package fakefeed

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Imitates ordering food. After "changed" it asks for permission first, uses other names, and wants to know the size. */
class Food(private val activity: Activity, private val content: FrameLayout) {
    private val sp = activity.getSharedPreferences("food", 0)
    private val changed get() = sp.getBoolean("changed", false)
    private var dish = ""
    private val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(30, 90, 30, 30) }

    fun start(intent: Intent) {
        if (intent.hasExtra("changed")) sp.edit().putBoolean("changed", intent.getBooleanExtra("changed", false)).apply()
        if (intent.hasExtra("broken")) sp.edit().putBoolean("broken", intent.getBooleanExtra("broken", false)).apply()
        content.removeAllViews()
        content.setBackgroundColor(Color.WHITE)
        content.addView(ScrollView(activity).apply { addView(page) })
        if (changed) ask() else home()
    }

    private fun clean(name: String) { page.removeAllViews(); Log.i("FakeFeed", "food page $name") }
    private fun text(value: String, size: Float = 18f) = TextView(activity).apply { text = value; textSize = size; setTextColor(Color.BLACK) }

    /** One row that can be pressed. Its texts are separate, as in most apps. */
    private fun row(vararg parts: String, run: () -> Unit) {
        val row = LinearLayout(activity).apply {
            isClickable = true
            setPadding(20, 34, 20, 34)
            parts.forEach { addView(text(it).apply { setPadding(0, 0, 26, 0) }) }
            // The page changes a moment later, as in real apps. Otherwise Android never reports the tap.
            setOnClickListener { Log.i("FakeFeed", "food pressed [${parts.joinToString(" ")}]"); postDelayed({ run() }, 60) }
        }
        page.addView(row)
        // Again and again, because rows still move while the app is starting.
        val tell = object : Runnable { override fun run() { if (row.isAttachedToWindow) { val at = IntArray(2).also(row::getLocationOnScreen); Log.i("FakeFeed", "food button [${parts.joinToString(" ")}] ${at[0] + 90} ${at[1] + row.height / 2}"); row.postDelayed(this, 1000) } } }
        row.postDelayed(tell, 700)
    }

    private fun ask() { clean("ask"); page.addView(text("Turn on notifications for offers", 24f)); row("Allow") { Log.i("FakeFeed", "food allowed"); home() }; row("Not now") { home() } }

    private fun home() {
        clean("home")
        row("Home", "Indiranagar") { }
        row(if (changed) "What are you craving today?" else "Search for restaurants and food") { search() }
        row("Food") { }
        row("Instamart") { }
        row("Biryani") { }
        row("Pizza") { }
        row("Truffles", "4.5", "30 mins") { }
        row("Empire Restaurant", "4.2", "25 mins") { }
    }

    private fun search() {
        clean("search")
        row("Back") { home() }
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val box = EditText(activity).apply {
            hint = if (changed) "Dishes and restaurants" else "Search"
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    while (page.childCount > 2) page.removeViewAt(2)
                    val name = s.toString().trim().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
                    if (name.length < 4) return
                    row("$name Thali", "Dish") { menu("$name Thali") }
                    row(name, "Dish") { menu(name) }
                    row("$name House", "Restaurant") { }
                }
            })
        }
        page.addView(box)
        page.addView(results)
        box.requestFocus()
        activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun menu(name: String) {
        clean("menu")
        if (sp.getBoolean("broken", false)) { page.addView(text("Oops, something went wrong", 24f)); row("Retry") { }; row("Home page") { home() }; return }
        row("Back") { home() }
        page.addView(text(name, 26f))
        row("ADD $name") { dish = name; if (changed) size() else added() }
        row("ADD Garlic Naan") { dish = "Garlic Naan"; added() }
    }

    private fun size() { clean("size"); page.addView(text("Choose your size", 24f)); row("Regular", "₹290") { }; row("Large", "₹390") { }; row("Add item to cart", "₹290") { added() } }

    private fun added() {
        clean("added")
        row("Back") { home() }
        page.addView(text("$dish is in your cart", 22f))
        row("ADD Garlic Naan") { }
        if (changed) row("Go to basket", "1 item") { cart() } else row("1 item", "₹290", "View cart") { cart() }
    }

    private fun cart() {
        clean("cart")
        Log.i("FakeFeed", "food cart [$dish]")
        row("Back") { home() }
        page.addView(text("$dish 1 ₹290", 22f))
        row("Add more items") { home() }
        row("Proceed to pay") { Log.i("FakeFeed", "PAID") }
    }
}
