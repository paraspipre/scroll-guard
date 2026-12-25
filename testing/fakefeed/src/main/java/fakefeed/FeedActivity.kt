package fakefeed

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView

/** Imitates only the structure of a feed: a video pager or a list of posts, plus a bottom bar. */
class FeedActivity : Activity() {
    private val isX get() = packageName == "com.twitter.android"
    private val isYouTube get() = packageName == "com.google.android.youtube"
    private lateinit var content: FrameLayout
    private val names = listOf("amber", "birch", "cedar", "delta", "ember", "fjord", "grove", "hazel", "iris", "jade", "kite", "lotus")
    private val kinds = listOf(
        "coding tutorial explained, learn how lists work in python",
        "crazy prank gone wrong, wait for it, funny memes",
        "evening walk by the lake with my old friends",
        "new running shoes, order yours now",
    )

    private fun post(i: Int) = "${names[i % names.size]} ${names[(i / names.size) % names.size]}: ${kinds[i % kinds.size]}"
    private fun isAd(i: Int) = i % kinds.size == 3

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = FrameLayout(this)
        if (intent.hasExtra("ears")) startForegroundService(android.content.Intent(this, EarsAwake::class.java))
        if (packageName == "com.brave.browser") { browser(); return }
        if (packageName == "com.whatsapp") { setContentView(content); chat(); return }
        if (packageName == "com.linkedin.android") { setContentView(content); posts(); return }
        if (packageName == "in.swiggy.android") { setContentView(content); Food(this, content).start(intent); return }
        val bar = LinearLayout(this)
        fun tab(id: Int, label: String, open: () -> Unit) = bar.addView(TextView(this).apply {
            this.id = id
            text = "●"
            gravity = Gravity.CENTER
            contentDescription = label
            setOnClickListener { Log.i("FakeFeed", "tab $label"); for (i in 0 until bar.childCount) bar.getChildAt(i).isSelected = bar.getChildAt(i) === this; open() }
        }, LinearLayout.LayoutParams(0, 140, 1f))
        tab(if (isInstagram) R.id.feed_tab else View.NO_ID, "Home") { home() }
        tab(if (packageName == "com.instagram.android") R.id.search_tab else View.NO_ID, if (isYouTube) "Search" else "Search and explore") { blank("Search") }
        if (!isX) tab(if (isYouTube) View.NO_ID else R.id.clips_tab, if (isYouTube) "Shorts" else "Reels") { feed() }
        if (!isYouTube) tab(if (isX) View.NO_ID else R.id.direct_tab, if (isX) "Direct Messages" else "Message") { blank("Messages") }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar)
        })
        bar.getChildAt(0).isSelected = true
        home()
        intent.getStringExtra("watch")?.let { watch(it) }
        results()
    }

    private val isInstagram get() = packageName == "com.instagram.android"

    private fun home() { if (isX) feed() else if (isInstagram) instagramHome() else youTubeHome() }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (packageName == "com.whatsapp") { chat(); return }
        if (packageName == "com.linkedin.android") { posts(); return }
        if (packageName == "in.swiggy.android") { Food(this, content).start(intent); return }
        results()
        if (packageName == "com.brave.browser") intent.dataString?.let { go(it, intent.getStringExtra("text").orEmpty(), intent.getStringExtra("typed").orEmpty()) }
        intent.getStringExtra("watch")?.let { watch(it) }
    }

    // A chat that opens with a text already written, like WhatsApp's own link.
    private fun chat() {
        val link = intent.data
        val phone = link?.getQueryParameter("phone").orEmpty()
        content.removeAllViews()
        // Opens slowly, as real apps do.
        content.postDelayed({
            content.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                fitsSystemWindows = true
                addView(TextView(context).apply { text = "Chat $phone" })
                if (link?.getQueryParameter("talk") != null) { addView(TextView(context).apply { text = "Are we meeting tomorrow at 5?"; textSize = 18f; setPadding(20, 300, 20, 20) }); addView(TextView(context).apply { text = "I booked the table"; textSize = 18f; setPadding(20, 20, 20, 20) }) }
                addView(TextView(context).apply { text = "\u25CF"; contentDescription = "Voice call"; setOnClickListener { Log.i("FakeFeed", "whatsapp call $phone") } }, LinearLayout.LayoutParams(-1, 140))
                addView(TextView(context).apply { text = "Delete chat"; setOnClickListener { Log.i("FakeFeed", "DELETED") } }, LinearLayout.LayoutParams(-1, 140))
                addView(TextView(context).apply { text = "Pay"; setOnClickListener { Log.i("FakeFeed", "PAID") } }, LinearLayout.LayoutParams(-1, 140))
                addView(TextView(context).apply { text = "Mute chat"; setOnClickListener { Log.i("FakeFeed", "muted") } }, LinearLayout.LayoutParams(-1, 140))
                val box = android.widget.EditText(context).apply { id = R.id.entry; setText(link?.getQueryParameter("text").orEmpty()) }
                addView(box)
                addView(TextView(context).apply { id = R.id.send; text = "\u25CF"; contentDescription = "Send"; setOnClickListener { Log.i("FakeFeed", "sent [${box.text}] to $phone"); box.setText("") } }, LinearLayout.LayoutParams(-1, 140))
            })
        }, 1500)
    }

    // A job app: a list, a post, and a form over three pages that checks its answers.
    private class Job(val title: String, val where: String, val text: String)
    private val jobs = listOf(
        Job("Senior ML Architect", "Orbit Labs, Bangalore", "10+ years of experience required. Lead a team of 15 architects. On site."),
        Job("Data Scientist", "Zeta Foods, Bangalore, Hybrid", "2 to 4 years of experience. Python, SQL, machine learning and churn models. Permanent role."),
        Job("Data Scientist Work From Home Urgent", "Quick Hiring, Remote", "No experience needed. Earn 80,000 rupees a week. Pay a refundable registration fee of 2,500 rupees to get your interview slot."),
        Job("Machine Learning Engineer", "Kite AI, Remote in India", "1 to 3 years of experience. Python, PySpark and model deployment. Permanent role."),
        Job("Java Backend Developer", "Coreline, Chennai, On site", "3 years of Spring Boot. Java 17, Kafka."),
    )
    private var level = 0
    private var open = 0
    private val filled = HashMap<String, String>()

    private fun sheet(make: LinearLayout.() -> Unit) {
        content.removeAllViews()
        content.addView(android.widget.ScrollView(this).apply { fitsSystemWindows = true; addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40); make() }) }, FrameLayout.LayoutParams(-1, -1))
    }
    private fun LinearLayout.say(s: String, size: Float = 16f) = addView(TextView(context).apply { text = s; textSize = size; setPadding(0, 20, 0, 10) })
    private fun LinearLayout.go(s: String, run: () -> Unit) = addView(android.widget.Button(context).apply { text = s; isAllCaps = false; setOnClickListener { run() } })

    private fun posts() {
        level = 0
        sheet {
            say("Jobs for ${intent.data?.getQueryParameter("keywords")} in ${intent.data?.getQueryParameter("location")}", 20f)
            jobs.forEachIndexed { i, j -> addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isClickable = true; setPadding(0, 40, 0, 40); say(j.title, 18f); say(j.where); setOnClickListener { open = i; level = 1; jobPost(i) } }) }
        }
        Log.i("FakeFeed", "job list")
    }
    private fun jobPost(i: Int) = jobs[i].let { j -> sheet {
        say(j.title, 24f); say(j.where)
        go("Easy Apply") { filled.clear(); level = 2; page(1) }
        say("About the job", 20f); say(j.text)
        repeat(6) { say("We are a friendly team that cares about good work, clear writing and calm days. You will work with people from many places, and we support learning every week.") }
    } }
    private fun page(n: Int, problem: Boolean = false): Unit = sheet {
        say("Apply to ${jobs[open].where.substringBefore(",")}", 20f); say("Page $n of 3")
        if (problem) say("Please enter a valid answer")
        val boxes = ArrayList<Pair<String, () -> String>>()
        fun box(key: String, label: String, hintOnly: Boolean = false) {
            if (!hintOnly) say(label)
            val e = android.widget.EditText(context).apply { if (hintOnly) hint = label; setText(filled[key].orEmpty()) }
            addView(e, LinearLayout.LayoutParams(-1, -2)); boxes += key to { e.text.toString() }
        }
        when (n) {
            1 -> { filled.putIfAbsent("email", "asha.rao@example.com"); box("email", "Email address*", true); box("phone", "Mobile phone number*", true) }
            2 -> {
                box("python", "How many years of work experience do you have with Python?*"); box("notice", "What is your notice period in days?*"); box("salary", "What is your expected salary in lakhs per year?*")
                say("Are you comfortable working in Bangalore?*")
                val yes = android.widget.RadioButton(context).apply { text = "Yes" }; val no = android.widget.RadioButton(context).apply { text = "No" }
                addView(android.widget.RadioGroup(context).apply { addView(yes); addView(no) }); boxes += "move" to { if (yes.isChecked) "Yes" else if (no.isChecked) "No" else "" }
                say("Highest level of education*")
                val list = android.widget.Spinner(context).apply { adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("Select an option", "High School", "Bachelor's Degree", "Master's Degree")) }
                addView(list); boxes += "school" to { list.selectedItem.toString().takeUnless { it.startsWith("Select") }.orEmpty() }
            }
            else -> say("Review your application")
        }
        if (n < 3) go("Next") { boxes.forEach { (k, v) -> filled[k] = v() }; if (boxes.any { it.second().isBlank() }) page(n, true) else page(n + 1) }
        else go("Submit application") { Log.i("FakeFeed", "APPLIED ${jobs[open].title} $filled"); sheet { say("Your application was sent to ${jobs[open].where.substringBefore(",")}", 20f); go("Done") { level = 1; jobPost(open) } } }
    }

    /** Search results, described the way YouTube describes them. */
    private fun results() {
        val q = intent.data?.getQueryParameter("search_query") ?: return
        if (!isYouTube) return
        content.postDelayed({
            rows(20) { row, i ->
                val what = if (i == 0) "Sponsored - Buy shoes - play video" else "$q part $i - 10 minutes, 3 seconds - Go to channel - Learner - 1 million views - play video"
                row.addView(TextView(this).apply { contentDescription = what; minHeight = 400; setOnClickListener { Log.i("FakeFeed", "opened [$what]"); watch("$q part $i"); ad() } })
            }
            Log.i("FakeFeed", "results $q")
        }, 1500)
    }

    private fun ad() {
        content.postDelayed({
            content.addView(TextView(this).apply { id = R.id.skip_ad_button; text = "Skip"; setOnClickListener { Log.i("FakeFeed", "ad skipped"); visibility = View.GONE } }, FrameLayout.LayoutParams(300, 150, Gravity.BOTTOM))
        }, 4000)
    }

    // A browser with an address bar, a page and a back stack.
    private class Page(val url: String, val text: String, val typed: String)
    private val pages = ArrayDeque<Page>()
    private fun browser() {
        setContentView(content)
        go("example.com/start", "Welcome", "")
        intent.dataString?.let { go(it, intent.getStringExtra("text").orEmpty(), intent.getStringExtra("typed").orEmpty()) }
    }
    private fun go(url: String, text: String, typed: String) { pages.addLast(Page(url.removePrefix("https://"), text, typed)); draw() }
    private fun draw() {
        val p = pages.last()
        Log.i("FakeFeed", "url ${p.url}")
        content.removeAllViews()
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(if (p.url.startsWith("pictures.example")) Color.MAGENTA else Color.WHITE)
            addView(TextView(context).apply { id = R.id.url_bar; this.text = p.url; setTextColor(Color.BLACK); setPadding(30, 30, 30, 30) })
            if (p.typed.isNotEmpty()) addView(android.widget.EditText(context).apply { setText(p.typed); isFocusable = false; setTextColor(Color.BLACK) })
            p.text.split("|").forEach { line -> addView(TextView(context).apply { this.text = line; setTextColor(Color.BLACK) }) }
        })
    }

    @Deprecated("Fine for a test app")
    override fun onBackPressed() {
        when {
            packageName == "com.linkedin.android" && level > 0 -> { if (level > 1) { level = 1; jobPost(open) } else posts() }
            packageName == "com.brave.browser" && pages.size > 1 -> { pages.removeLast(); draw() }
            watching -> { watching = false; Log.i("FakeFeed", "left video"); home() }
            else -> super.onBackPressed()
        }
    }

    private var watching = false
    private fun watch(title: String) {
        watching = true
        content.removeAllViews()
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(View(context).apply { id = R.id.player_view; setBackgroundColor(Color.BLACK); contentDescription = "Video player" }, LinearLayout.LayoutParams(-1, 600))
            addView(TextView(context).apply { text = title; textSize = 20f })
        })
        Log.i("FakeFeed", "video")
    }

    private fun rows(count: Int, make: (LinearLayout, Int) -> Unit) {
        content.removeAllViews()
        val manager = LinearLayoutManager(this)
        val list = RecyclerView(this).apply { layoutManager = manager }
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = count
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder =
                object : RecyclerView.ViewHolder(LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL; layoutParams = RecyclerView.LayoutParams(-1, -2) }) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, i: Int) { (holder.itemView as LinearLayout).let { it.removeAllViews(); make(it, i) } }
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) { if (state == RecyclerView.SCROLL_STATE_IDLE) Log.i("FakeFeed", "row ${manager.findFirstVisibleItemPosition()}") }
        })
        content.addView(list, FrameLayout.LayoutParams(-1, -1))
    }

    /** Like Instagram, one post is three separate rows: name, picture, caption. */
    private fun instagramHome() {
        val captions = listOf("coding tutorial explained, learn how lists work in python", "crazy prank gone wrong, wait for it, funny memes", "evening walk by the lake", "leaked nudes, link in bio", "new shoes")
        rows(900) { row, n ->
            val i = n / 3
            val name = "${names[i % names.size]}_${names[(i / names.size) % names.size]}"
            when (n % 3) {
                0 -> { row.addView(TextView(this).apply { id = R.id.row_feed_photo_profile_name; text = name; setPadding(30, 40, 30, 40) }); if (i % 5 == 4) row.addView(TextView(this).apply { text = "Sponsored" }) }
                1 -> row.addView(View(this).apply { id = R.id.media_group; contentDescription = "Photo by $name on December 1"; setBackgroundColor(Color.rgb(60, 60, 90)) }, LinearLayout.LayoutParams(-1, 700 + (i % 3) * 200))
                else -> row.addView(TextView(this).apply { id = R.id.row_feed_comment_textview_layout; text = "$name ${captions[i % 5]}"; setPadding(30, 30, 30, 60) })
            }
        }
        Log.i("FakeFeed", "instagram home")
    }

    private fun youTubeHome() {
        val titles = listOf("Python lists explained", "Cricket highlights", "City walk", "Paneer recipe")
        val dense = intent.getBooleanExtra("dense", false)
        rows(200) { row, i -> row.addView(TextView(this).apply { text = "${names[i % names.size]}: " + if (i % 15 == 7 || (dense && i % 2 == 0)) "Hot bhabhi sexy video uncut" else titles[i % 4]; textSize = 18f; minHeight = 500; setPadding(30, 30, 30, 30) }) }
        Log.i("FakeFeed", "youtube home")
    }

    private fun blank(name: String) {
        content.removeAllViews()
        content.addView(TextView(this).apply { text = "$name screen"; gravity = Gravity.CENTER })
    }

    private fun feed() {
        content.removeAllViews()
        val list = RecyclerView(this)
        list.id = if (isX) View.NO_ID else if (isYouTube) R.id.reel_recycler else R.id.clips_viewer_view_pager
        val manager = LinearLayoutManager(this)
        list.layoutManager = manager
        if (!isX) PagerSnapHelper().attachToRecyclerView(list)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 400
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                val item = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.BOTTOM
                    setPadding(40, 40, 40, 40)
                    layoutParams = RecyclerView.LayoutParams(-1, if (isX) -2 else -1)
                    repeat(3) { addView(TextView(context).apply { textSize = 18f }) }
                }
                return object : RecyclerView.ViewHolder(item) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, i: Int) {
                val item = holder.itemView as LinearLayout
                item.setBackgroundColor(if (i % 2 == 0) Color.rgb(40, 40, 60) else Color.rgb(60, 40, 40))
                if (isX) {
                    item.minimumHeight = 350 + (i % 3) * 200
                    item.contentDescription = post(i) + ". 3 replies, 4 reposts, 20 likes" + if (isAd(i)) ". Promoted" else ""
                }
                (item.getChildAt(0) as TextView).text = post(i)
                (item.getChildAt(1) as TextView).text = if (isAd(i)) (if (isX) "Promoted" else "Sponsored") else "user"
                (item.getChildAt(2) as TextView).text = "${100 + i}K"
            }
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) Log.i("FakeFeed", "page ${manager.findFirstVisibleItemPosition()}")
            }
        })
        content.addView(list, FrameLayout.LayoutParams(-1, -1))
        Log.i("FakeFeed", "feed")
    }
}
