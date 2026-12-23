package com.paras.scrollguard

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

class Link(val title: String, val address: String, val site: String)
class WebPage(val title: String, val address: String, val text: String) { val site get() = Web.site(address) }
class Listing(val title: String, val price: Int, val address: String)

/**
 * Opens web pages the way a browser does and reads their text. It never signs in, fills in, downloads or buys,
 * and when a site asks whether it is a robot, it leaves.
 */
class Web(private val context: Context) {
    var view: WebView? = null
        private set

    @SuppressLint("SetJavaScriptEnabled")
    private fun ready(): WebView = view ?: WebView(context).also { w ->
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        // Only the text matters here, so pictures would only cost time and data.
        w.settings.loadsImagesAutomatically = false
        w.settings.blockNetworkImage = true
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        w.settings.setGeolocationEnabled(false)
        w.settings.mediaPlaybackRequiresUserGesture = true
        w.webViewClient = object : WebViewClient() {
            // Pages may not start other apps or lead into the home network.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !allowed(request.url.toString())
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { Trace.log("web page gone"); drop(); return true }
        }
        // It may never be on screen, so it gets a size of its own.
        val screen = context.resources.displayMetrics
        w.measure(android.view.View.MeasureSpec.makeMeasureSpec(screen.widthPixels, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(screen.heightPixels, android.view.View.MeasureSpec.EXACTLY))
        w.layout(0, 0, screen.widthPixels, screen.heightPixels)
        view = w
    }

    private val turn = kotlinx.coroutines.sync.Mutex()
    /** One page after the other, if two jobs share this tab. */
    suspend fun <T> alone(work: suspend Web.() -> T): T = turn.withLock { work() }

    private fun drop() { val w = view ?: return; view = null; (w.parent as? ViewGroup)?.removeView(w); runCatching { w.stopLoading(); w.destroy() } }
    suspend fun close() = withContext(Dispatchers.Main) { drop() }

    private suspend fun js(code: String): String? = suspendCancellableCoroutine { c ->
        val w = view
        if (w == null) c.resume(null) else w.evaluateJavascript("(function(){try{return JSON.stringify($code)}catch(e){return null}})()") { v -> if (c.isActive) c.resume(runCatching { JSONTokener(v).nextValue() as? String }.getOrNull()) }
    }

    /** Waits until the page stops growing. False if it didn't open or shows a robot check. */
    private suspend fun open(address: String): Boolean {
        if (!allowed(address)) return false
        val began = System.currentTimeMillis()
        ready().loadUrl(address)
        var last = -1
        var calm = 0
        while (System.currentTimeMillis() - began < 20_000) {
            delay(500)
            val o = js("{s:document.readyState,n:(document.body?document.body.innerText.length:0),u:location.href}")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
            if (o.optString("u").startsWith("about:")) continue
            val size = o.optInt("n")
            calm = if (size == last && size > 0) calm + 1 else 0
            last = size
            if ((o.optString("s") == "complete" && calm >= 2) || (size > 1500 && calm >= 4)) break
        }
        return last > 0
    }

    private val text = "{t:document.title,u:location.href,x:(function(){var b='';document.querySelectorAll('article,main,[role=main]').forEach(function(e){var t=e.innerText||'';if(t.length>b.length)b=t});var all=document.body.innerText||'';return (b.length>600?b:all).slice(0,40000)})()}"

    suspend fun read(address: String): WebPage? = withContext(Dispatchers.Main) {
        if (!open(address)) return@withContext null
        val o = js(text)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@withContext null
        val page = WebPage(o.optString("t"), o.optString("u"), o.optString("x"))
        Trace.log("web page [${page.site}] ${page.text.length} letters")
        when {
            robotCheck(page.title + "\n" + page.text) -> null
            Adult.address(page.address) || Adult.text(page.title) || Adult.page(page.text.lines()) -> null
            else -> page
        }
    }

    /** Results of one search engine, one per site. */
    suspend fun search(question: String, engine: String): List<Link> = withContext(Dispatchers.Main) {
        if (!open(engine.replace("{q}", Uri.encode(question)))) return@withContext emptyList()
        val raw = js("Array.prototype.slice.call(document.querySelectorAll('a[href]')).map(function(a){return [(a.innerText||'').trim().replace(/\\s+/g,' ').slice(0,200),a.href]}).filter(function(x){return x[0].length>12}).slice(0,120)") ?: return@withContext emptyList()
        val own = site(engine)
        val found = JSONArray(raw).let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } }.mapNotNull { (title, address) -> result(title, address, own) }
        found.distinctBy { it.site }.also { Trace.log("web search ${it.size} results from $own") }
    }

    /** Products on the search page of a shop. Null if the shop didn't open or wants to check who is asking. */
    suspend fun listings(address: String, card: String, product: String): List<Listing>? = withContext(Dispatchers.Main) {
        if (!open(address.replace("{q}", Uri.encode(product)))) return@withContext null
        val cards = if (card == "auto") AUTO else "Array.prototype.slice.call(document.querySelectorAll(${JSONObject.quote(card)}))"
        suspend fun look(): List<Listing> {
            val raw = js("$cards.map(function(e){var a=e.querySelector('a[href]')||e.closest('a[href]');return [(e.innerText||'').trim().slice(0,600),a?a.href:location.href]}).filter(function(x){return x[0].indexOf('₹')>=0}).slice(0,40)") ?: return emptyList()
            return JSONArray(raw).let { a -> (0 until a.length()).mapNotNull { a.getJSONArray(it).let { p -> listing(p.getString(0), p.getString(1)) } } }
        }
        // Shops often show their products a moment after the page itself.
        var list = look()
        for (n in 0 until 3) { if (list.isNotEmpty()) break; delay(1500); list = look() }
        Trace.log("web shop ${site(address)} ${list.size} products")
        if (list.isEmpty()) js("{x:document.title+' '+document.body.innerText.slice(0,2000)}").let { x -> Trace.log("web shop empty [${x?.take(260)}]"); if (x == null || robotCheck(x)) return@withContext null }
        list
    }

    companion object {
        /** Some shops give their product cards no name. A card is then the smallest box with a price and a line of text that could be a title. */
        const val AUTO = "(function(){var o=[];document.querySelectorAll('div,span').forEach(function(e){if(e.children.length||!/₹\\s?[\\d,]{3,}/.test(e.textContent))return;var p=e;for(var i=0;i<12;i++){p=p.parentElement;if(!p)return;var t=p.innerText||'';if((t.match(/₹/g)||[]).length>5||t.length>800)return;if(t.split('\\n').some(function(l){return l.trim().length>18&&l.indexOf('₹')<0})){if(o.indexOf(p)<0)o.push(p);return}}});return o})()"

        fun site(address: String): String = runCatching { URI(address.substringBefore('?').substringBefore('#').replace("{q}", "")).host.orEmpty().removePrefix("www.").removePrefix("m.") }.getOrDefault("")

        /** Only encrypted pages on the open web. No addresses of machines nearby. */
        fun allowed(address: String): Boolean {
            if (!address.startsWith("https://")) return false
            val host = runCatching { Uri.parse(address).host }.getOrNull().orEmpty()
            return "." in host && !Regex("[\\d.]+|.*\\.(local|lan|internal|home|localhost)").matches(host) && ":" !in host && !Adult.address(host)
        }

        fun robotCheck(text: String) = text.length < 6000 && Regex("unusual traffic|not a robot|are you (a )?(human|robot)|verify (that )?you are (a )?human|captcha|checking your browser|access denied|enter the characters you see|click the button below to continue|sorry, we just need to make sure", RegexOption.IGNORE_CASE).containsMatchIn(text)

        /** A result has a real address behind it, or the engine's own forwarding link with the address written on it. */
        fun result(title: String, address: String, own: String): Link? {
            var to = address
            Regex("[?&]uddg=([^&]+)").find(address)?.let { to = java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }
            var site = site(to)
            if (site == own || site.endsWith(".$own")) {
                val wiki = own.endsWith("wikipedia.org") && Regex("/wiki/[^:]+$").containsMatchIn(to) && "Main_Page" !in to
                val shown = Regex("https?://([\\w.-]+\\.[a-z]{2,})").find(title)?.groupValues?.get(1)?.removePrefix("www.")
                if (wiki) site = "$own ${to.substringAfterLast('/')}" else if ("/go/" in to && shown != null) site = shown else return null
            }
            if (!to.startsWith("https://") || Config.skipSites.any { site == it || site.endsWith(".$it") } || Regex("\\.(pdf|docx?|xlsx?|zip|apk)$").containsMatchIn(to.substringBefore('?').lowercase())) return null
            return Link(title, to, site)
        }

        /** Finds the price to pay now. Some shops write the old price first, and all of them add bank offers, exchange values and monthly rates. */
        fun listing(text: String, address: String): Listing? {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val other = Regex("/ ?month|\\bemi\\b|per month|\\boff\\b|coupon|cashback|m\\.?r\\.?p|bank offer|exchange|save ", RegexOption.IGNORE_CASE)
            val prices = lines.withIndex().filterNot { (i, l) -> other.containsMatchIn(l) || Regex("up ?to|m\\.?r\\.?p\\.?:?|save( extra)?", RegexOption.IGNORE_CASE).matches(lines.getOrNull(i - 1).orEmpty()) || Regex(".*(bank offer|on exchange|per month|/ ?month).*", RegexOption.IGNORE_CASE).matches(lines.getOrNull(i + 1).orEmpty()) }
                .flatMap { Regex("₹\\s?([\\d,]+)").findAll(it.value).toList() }.mapNotNull { m -> m.groupValues[1].replace(",", "").takeIf { it.length in 1..8 }?.toIntOrNull() }
            val reduced = lines.any { Regex("\\d{1,2}%( off)?").matches(it) }
            val price = if (reduced && prices.size > 1 && prices[1] < prices[0]) prices[1] else prices.firstOrNull() ?: return null
            val names = lines.filter { "₹" !in it && !Regex("sponsored.*|.*(ratings?|reviews?|delivery|bought in past|out of 5|best ?seller|add to (cart|compare)|currently unavailable).*", RegexOption.IGNORE_CASE).matches(it) }
            val at = names.indices.maxByOrNull { minOf(names[it].length, 120) } ?: return null
            // Some shops write the brand on a line of its own above the name.
            val brand = names.getOrNull(at - 1)?.takeIf { it.length in 2..20 && it.any(Char::isLetter) && !names[at].startsWith(it, true) && !Regex("ad|new|★", RegexOption.IGNORE_CASE).matches(it) }
            val title = listOfNotNull(brand, names[at]).joinToString(" ")
            return if (price > 0 && title.length > 5) Listing(title.take(140), price, address) else null
        }

        /** The parts of a long page that have to do with the question, in their old order. */
        fun passages(text: String, question: String, limit: Int = 2800): String {
            val words = Hands.squash(question).split(' ').filter { it.length > 2 && it !in filler }.map { it.take(6) }.toSet()
            val lines = text.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.length > 25 }.distinct().flatMap { if (it.length > 500) it.chunked(500) else listOf(it) }
            val scored = lines.withIndex().map { (i, l) ->
                val low = Hands.squash(l)
                val hits = words.count { it in low }
                // Early lines and lines with figures are more often the answer.
                Triple(i, l, hits * 3.0 + (if (Regex("\\d").containsMatchIn(l)) 0.7 else 0.0) + (if (i < 12) 0.6 else 0.0) - (if (hits == 0) 2 else 0))
            }.sortedByDescending { it.third }
            var size = 0
            return scored.takeWhile { size += it.second.length + 1; size <= limit }.sortedBy { it.first }.joinToString("\n") { it.second }
        }
        private val filler = setOf("the", "and", "for", "what", "which", "how", "when", "where", "who", "why", "are", "was", "does", "did", "can", "with", "from", "that", "this", "best", "good", "much", "many")
    }
}
