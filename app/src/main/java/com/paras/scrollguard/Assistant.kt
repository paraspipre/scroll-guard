package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.net.Uri

/** What to say, what to open, and files to choose from. */
class Reply(val say: String, val open: Intent? = null, val choices: List<Found> = emptyList(), val stay: Boolean = false)

/** Finds and opens things. It has no way to delete, send, buy or change anything outside this app. */
class Assistant(private val context: Context) {

    fun handle(spoken: String): Reply = if (Talker.inDanger(spoken)) Reply(Talker.HELP, stay = true) else action(spoken) ?: Reply(Commands(context).run(clean(spoken)))

    /**
     * Does what was asked, or returns null if nothing was. While [talking], only clear requests count,
     * so that "find me a reason to get up early" stays part of the conversation.
     */
    fun action(spoken: String, talking: Boolean = false): Reply? {
        if (Talker.inDanger(spoken)) return null
        val t = clean(spoken)
        fun has(p: String) = Regex("\\b($p)\\b").containsMatchIn(t)
        if (t.isEmpty()) return Reply("Yes? Try: find my Aadhaar card.")
        if (has("delete|erase|remove|trash|rename|move|edit") && !has("goal") && (!talking || has("photos?|files?|videos?|pictures?|images?|documents?|folder|screenshots?|card"))) return Reply("I can only find and open things. I never delete or change your files.")
        if (Regex("^show me more\\b").containsMatchIn(t)) return Reply(Commands(context).run(t))

        if (has("search|google|browse|find|show|open|look|play|watch") && Adult.text(t)) return Reply("You're not allowed to watch this.")
        web(t)?.let { return it }
        Regex("^(open|launch|start|go to|run)\\s+(.+)").find(t)?.let { m ->
            val what = m.groupValues[2].removePrefix("the ").removeSuffix(" app").trim()
            // "Start again" and "start focus" belong to the guard.
            val file = Finder.Ask.from(what).let { it.document != null || it.kind != null }
            if (!file) app(what)?.let { return it }
            if (m.groupValues[1] == "open" && (!talking || file)) return find(what)
        }
        Regex("^(find|show me|show|search|get|where is|where are|look for|i need|give me)\\s+(.+)").find(t)?.let { if (!talking || onPhone(it.groupValues[2])) return find(it.groupValues[2]) }
        val ask = Finder.Ask.from(t)
        if (ask.document != null && t.split(' ').size <= 4) return find(t)
        if (talking && guard.containsMatchIn(t)) return Reply(Commands(context).run(t))
        return null
    }

    private val guard = Regex("^(focus|pause|resume|unpause|unlock|block|lock|close|stop focus|end focus|my goal|set (a |my )?(goal|limit)|turn (on|off)|switch (on|off)|spoilers? for)\\b|^i did \\d+|^how (much|long) .*scroll")

    private fun onPhone(what: String) = Finder.Ask.from(what).let { it.document != null || it.kind != null } ||
        Regex("\\b(photos?|pictures?|images?|videos?|files?|pdfs?|documents?|screenshots?|gallery|folder)\\b").containsMatchIn(what)

    /** "Search for X", "search X on YouTube", "google X". */
    private fun web(t: String): Reply? {
        val place = "(?:\\s+(?:in|on|from|using)\\s+(?:the\\s+)?(browser|chrome|google|internet|web|youtube|maps|play store|instagram|x|twitter|amazon|flipkart))?"
        val m = Regex("^(?:search|google|look up|browse)\\s+(?:(?:in|on)\\s+(?:the\\s+)?(browser|chrome|google|internet|web|youtube|maps|play store)\\s+)?(?:for\\s+)?(.+?)$place$").find(t) ?: return null
        val where = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val what = m.groupValues[2].trim()
        // "Search my photos" means this phone, not the web.
        if (where.isEmpty() && (Regex("\\b(my|gallery|photos?|videos?|files?|folder|screenshots?)\\b").containsMatchIn(what) || Finder.Ask.from(what).document != null)) return null
        if (Adult.text(what)) return Reply("You're not allowed to watch this.")
        val q = Uri.encode(what)
        val link = when (where) {
            "youtube" -> "https://www.youtube.com/results?search_query=$q"
            "maps" -> "https://www.google.com/maps/search/?api=1&query=$q"
            "play store" -> "https://play.google.com/store/search?q=$q"
            "x", "twitter" -> "https://x.com/search?q=$q"
            "amazon" -> "https://www.amazon.in/s?k=$q"
            "flipkart" -> "https://www.flipkart.com/search?q=$q"
            else -> "https://www.google.com/search?q=" + if (where == "instagram") Uri.encode("instagram $what") else q
        }
        return Reply("Searching for $what.", Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun app(what: String): Reply? {
        val manager = context.packageManager
        val apps = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(manager).toString() to it.activityInfo.packageName }
        val name = bestApp(what, apps.map { it.first }) ?: return null
        val open = manager.getLaunchIntentForPackage(apps.first { it.first == name }.second) ?: return null
        return Reply("Opening $name.", open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun find(what: String): Reply {
        if (!Finder.allowed(context) && prefsFolder() == null)
            return Reply("Let me look at your photos first. I can only read them.", Intent(context, PixieActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val finder = Finder(context)
        try {
            finder.list()
            val found = finder.search(what)
            val (read, all) = finder.progress()
            val rest = if (read < all) " I've read $read of $all pictures so far." else ""
            if (read < all) Finder.start(context, 300)
            return when {
                found.isEmpty() -> Reply("I couldn't find ${what.removePrefix("my ")}.$rest")
                found.size == 1 || found[0].score - found[1].score >= 4 -> Reply("Here it is.", Finder.view(found[0]))
                else -> Reply("I found ${if (found.size >= 20) "many" else "${found.size}"}. Tap the one you want.$rest", choices = found.take(6))
            }
        } finally { finder.close() }
    }

    private fun prefsFolder() = Finder(context).use { it.folder }

    companion object {
        fun clean(spoken: String): String {
            val name = Config.assistantName.lowercase()
            return spoken.lowercase().replace(Regex("[?!,]|\\.$"), " ").replace(Regex("\\s+"), " ").trim()
                .replace(Regex("^(hey|hi|ok|okay)?\\s*(${Regex.escape(name)}|pixi|pixy|picsy)\\b\\s*"), "")
                .replace(Regex("^(please|can you|could you|will you)\\s+(please\\s+)?"), "").replace(Regex("\\s+(please|for me)$"), "").trim()
        }

        /** The app whose name is closest, allowing for small hearing mistakes. */
        fun bestApp(what: String, names: List<String>): String? {
            fun flat(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
            val w = flat(what)
            if (w.length < 2 && w != "x") return null
            names.firstOrNull { flat(it) == w }?.let { return it }
            if (w.length < 3) return null
            names.filter { flat(it).startsWith(w) }.minByOrNull { it.length }?.let { return it }
            names.filter { n -> n.lowercase().split(' ').any { flat(it) == w } }.minByOrNull { it.length }?.let { return it }
            return names.map { it to distance(flat(it), w) }.filter { it.second <= w.length / 5 }.minByOrNull { it.second }?.first
        }

        private fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val next = IntArray(b.length + 1); next[0] = i
                for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                row = next
            }
            return row[b.length]
        }
    }
}
