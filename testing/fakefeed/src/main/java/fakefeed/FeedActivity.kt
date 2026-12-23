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
        val bar = LinearLayout(this)
        fun tab(id: Int, label: String, open: () -> Unit) = bar.addView(TextView(this).apply {
            this.id = id
            text = "●"
            gravity = Gravity.CENTER
            contentDescription = label
            setOnClickListener { Log.i("FakeFeed", "tab $label"); open() }
        }, LinearLayout.LayoutParams(0, 140, 1f))
        tab(View.NO_ID, "Home") { if (isX) feed() else blank("Home") }
        tab(if (packageName == "com.instagram.android") R.id.search_tab else View.NO_ID, if (isYouTube) "Search" else "Search and explore") { blank("Search") }
        if (!isX) tab(if (isYouTube) View.NO_ID else R.id.clips_tab, if (isYouTube) "Shorts" else "Reels") { feed() }
        if (!isYouTube) tab(if (isX) View.NO_ID else R.id.direct_tab, if (isX) "Direct Messages" else "Message") { blank("Messages") }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar)
        })
        if (isX) feed() else blank("Home")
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
