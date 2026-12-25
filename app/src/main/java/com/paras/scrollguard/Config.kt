package com.paras.scrollguard

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rules the app reads from remote/config.json on GitHub, so many fixes need no new install.
 * It holds data only, never code. A copy ships inside the app, so everything works offline.
 */
object Config {
    private const val URL_CONFIG = "https://raw.githubusercontent.com/paraspipre/scroll-guard/main/remote/config.json"
    private const val SIX_HOURS = 6 * 60 * 60_000L
    @Volatile private var data = JSONObject()
    @Volatile private var ready = false

    @Synchronized
    fun init(context: Context) {
        if (ready) return
        val shipped = JSONObject(context.assets.open("config.json").bufferedReader().use { it.readText() })
        val saved = runCatching { JSONObject(file(context).readText()) }.getOrNull()?.takeIf { valid(it) }
        data = if (saved != null && saved.optInt("revision") > shipped.optInt("revision")) saved else shipped
        ready = true
    }

    private fun file(context: Context) = File(context.filesDir, "config.json")

    /** A broken file on GitHub must never break the app, so anything incomplete is ignored. */
    internal fun valid(json: JSONObject): Boolean = runCatching {
        require(json.getInt("revision") > 0)
        Prefs.APPS.keys.forEach { require(json.getJSONObject("screens").getJSONObject(it).getJSONArray("feed_ids").length() > 0) }
        listOf("junk", "rage", "compare", "learning", "useful", "ad_labels").forEach {
            val words = json.getJSONObject("words").getJSONArray(it)
            // An empty or one-letter word would match every post.
            for (i in 0 until words.length()) require(words.getString(i).trim().length >= 2)
        }
        val adult = json.getJSONObject("adult")
        listOf("site_parts", "site_endings", "words", "safe_words").forEach {
            val words = adult.getJSONArray(it)
            for (i in 0 until words.length()) require(words.getString(i).trim().length >= 3)
        }
        require(adult.getDouble("picture_limit") in 0.5..1.0)
        val wake = json.getJSONObject("wake")
        require(URL(wake.getString("url")).let { it.protocol == "https" && it.host in setOf("huggingface.co", "github.com") })
        require(Regex("[A-Za-z0-9._-]+").matches(wake.getString("folder")) && wake.getString("sha256").length == 64)
        json.optJSONObject("talk")?.let { talk ->
            require(URL(talk.getString("url")).let { it.protocol == "https" && it.host in setOf("huggingface.co", "github.com") })
            require(Regex("[A-Za-z0-9._-]+").matches(talk.getString("file")) && talk.getString("sha256").length == 64 && talk.getLong("bytes") > 0 && talk.getLong("memory") > 0)
            require(talk.getString("file") != json.getJSONObject("model").getString("file"))
        }
        val documents = json.getJSONArray("documents")
        for (i in 0 until documents.length()) Regex(documents.getJSONObject(i).optString("pattern"))
        val model = json.getJSONObject("model")
        require(URL(model.getString("url")).let { it.protocol == "https" && it.host in setOf("huggingface.co", "github.com") })
        require(Regex("[A-Za-z0-9._-]+").matches(model.getString("file")))
        require(json.getString("apk_url").startsWith("https://github.com/paraspipre/scroll-guard/"))
        val answers = json.getJSONObject("prompt").getJSONObject("answers")
        answers.keys().forEach { key -> Verdict.valueOf(answers.getString(key)) }
        true
    }.getOrDefault(false)

    /** Checks GitHub at most every six hours unless [force]. Calls [done] with a sentence, off the main thread. */
    fun refresh(context: Context, force: Boolean = false, done: (String) -> Unit = {}) {
        val app = context.applicationContext
        init(app)
        val sp = Prefs(app).sp
        if (!force && System.currentTimeMillis() - sp.getLong("config_checked", 0L) < SIX_HOURS) return
        sp.edit().putLong("config_checked", System.currentTimeMillis()).apply()
        Thread {
            done(runCatching {
                val connection = URL(URL_CONFIG).openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                val text = try {
                    connection.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            require(out.size() < 300_000)
                        }
                        out.toString("UTF-8")
                    }
                } finally { connection.disconnect() }
                val fresh = JSONObject(text)
                when {
                    !valid(fresh) -> "The rules on GitHub have a mistake, so I kept the current ones."
                    fresh.getInt("revision") <= data.optInt("revision") -> "You have the latest rules."
                    else -> { file(app).writeText(text); data = fresh; "New rules installed." }
                }
            }.getOrElse { "Could not reach GitHub. Try again later." })
        }.start()
    }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).map { array.getString(it) }

    val revision: Int get() = data.optInt("revision")
    val message: String get() = data.optString("message")
    val apkUrl: String get() = data.optString("apk_url")
    val latestName: String get() = data.optString("latest_version_name")
    val latestCode: Int get() = data.optInt("latest_version_code")

    fun words(name: String): List<String> = strings(data.optJSONObject("words")?.optJSONArray(name))
    fun screen(app: String, name: String): List<String> =
        strings(data.optJSONObject("screens")?.optJSONObject(app)?.optJSONArray(name))
    fun tab(app: String, purpose: Purpose): Pair<List<String>, List<String>>? =
        data.optJSONObject("screens")?.optJSONObject(app)?.optJSONObject(purpose.name)
            ?.let { strings(it.optJSONArray("ids")) to strings(it.optJSONArray("labels")) }
    fun appDisabled(app: String): Boolean = app in strings(data.optJSONArray("disabled_apps"))

    private val model: JSONObject get() = data.optJSONObject("model") ?: JSONObject()
    val modelFile: String get() = model.optString("file", "model.litertlm")
    val modelUrl: String get() = model.optString("url")
    val modelBytes: Long get() = model.optLong("bytes")
    val modelHash: String get() = model.optString("sha256")

    private val talk: JSONObject get() = data.optJSONObject("talk") ?: JSONObject()
    val talkFile: String get() = talk.optString("file")
    val talkUrl: String get() = talk.optString("url")
    val talkBytes: Long get() = talk.optLong("bytes")
    val talkHash: String get() = talk.optString("sha256")
    /** The least total memory a phone needs for it. */
    val talkMemory: Long get() = talk.optLong("memory", Long.MAX_VALUE)
    val talkSystem: String get() = talk.optString("system")

    private val adult: JSONObject get() = data.optJSONObject("adult") ?: JSONObject()
    fun adultList(name: String): List<String> = strings(adult.optJSONArray(name))
    /** Browser package to the names of its address bar. */
    val browsers: Map<String, List<String>>
        get() = adult.optJSONObject("browsers")?.let { b -> b.keys().asSequence().associateWith { strings(b.optJSONArray(it)) } }.orEmpty()
    val pictureLimit: Float get() = adult.optDouble("picture_limit", 0.85).toFloat()

    private val brain: JSONObject get() = data.optJSONObject("brain") ?: JSONObject()
    /** Instructions for understanding a request, and for choosing the next step on a screen. */
    val requestSystem: String get() = brain.optString("request")
    val agentSystem: String get() = brain.optString("agent")
    val judgeSystem: String get() = brain.optString("judge")
    val formSystem: String get() = brain.optString("form")
    val replySystem: String get() = brain.optString("reply")
    val draftSystem: String get() = brain.optString("draft")
    val slotSystem: String get() = brain.optString("slots")
    val resumeSystem: String get() = brain.optString("resume")
    val lookSystem: String get() = brain.optString("look")
    val copySystem: String get() = brain.optString("copy")

    val planSystem: String get() = brain.optString("plan")
    val noteSystem: String get() = brain.optString("note")
    val answerSystem: String get() = brain.optString("answer")
    val inboxSystem: String get() = brain.optString("inbox")
    val shopSystem: String get() = brain.optString("shop")

    class Shop(val name: String, val address: String, val card: String)
    private val web: JSONObject get() = data.optJSONObject("web") ?: JSONObject()
    val engines: List<String> get() = web.optJSONArray("engines")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
    val skipSites: List<String> get() = web.optJSONArray("skip")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
    val shops: List<Shop> get() = web.optJSONArray("shops")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Shop(o.getString("name"), o.getString("url"), o.getString("card")) } } }.orEmpty()

    class JobSite(val name: String, val app: String, private val url: String, private val urlAnywhere: String, val warning: String) {
        fun link(role: String, place: String): String {
            fun dash(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            return (if (place.isEmpty()) urlAnywhere else url).replace("{role}", android.net.Uri.encode(role)).replace("{place}", android.net.Uri.encode(place)).replace("{role-}", dash(role)).replace("{place-}", dash(place))
        }
    }
    val jobSites: Map<String, JobSite>
        get() = data.optJSONObject("jobs")?.let { o -> o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { JobSite(it.getString("name"), it.getString("app"), it.getString("url"), it.optString("url_anywhere", it.getString("url")), it.optString("warning")) } } }.orEmpty()
    val requestWords: List<String> get() = strings(brain.optJSONArray("request_words"))

    private val hands: JSONObject get() = data.optJSONObject("hands") ?: JSONObject()
    private fun map(name: String): Map<String, String> = hands.optJSONObject(name)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
    /** Pixie never taps or types in these. */
    val moneyApps: List<String> get() = strings(hands.optJSONArray("money_apps"))
    /** Spoken browser name to its app. An empty app means the phone's usual browser. */
    val browserNames: Map<String, String> get() = map("browsers")
    val sites: Map<String, String> get() = map("sites")

    private val wake: JSONObject get() = data.optJSONObject("wake") ?: JSONObject()
    val wakePhrase: String get() = wake.optString("phrase", "hey pixie")
    val assistantName: String get() = wakePhrase.substringAfterLast(' ').replaceFirstChar { it.uppercase() }
    /** The phrase as written on screen. */
    val wakeTitle: String get() = wakePhrase.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    val wakeConfidence: Double get() = wake.optDouble("confidence", 0.8)
    val wakeFolder: String get() = wake.optString("folder")
    val wakeUrl: String get() = wake.optString("url")
    val wakeHash: String get() = wake.optString("sha256")

    class Document(val name: String, val say: List<String>, val text: List<String>, val pattern: Regex?, val with: List<String>)
    val documents: List<Document>
        get() = data.optJSONArray("documents")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it).let { d ->
                Document(d.getString("name"), strings(d.getJSONArray("say")), strings(d.getJSONArray("text")), d.optString("pattern").takeIf { p -> p.isNotEmpty() }?.let(::Regex), strings(d.optJSONArray("with")))
            } }
        }.orEmpty()

    private val prompt: JSONObject get() = data.optJSONObject("prompt") ?: JSONObject()
    val promptSystem: String get() = prompt.optString("system")
    val promptExamples: List<Pair<String, String>>
        get() = prompt.optJSONArray("examples")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { e -> e.getString(0) to e.getString(1) } } }.orEmpty()
    val promptAnswers: Map<String, Verdict>
        get() = prompt.optJSONObject("answers")?.let { a -> a.keys().asSequence().associateWith { Verdict.valueOf(a.getString(it)) } }.orEmpty()

    private val plans: JSONObject get() = data.optJSONObject("plans") ?: JSONObject()
    val price: String get() = plans.optString("price")
    val plusFeatures: List<String> get() = strings(plans.optJSONArray("plus"))
    val everythingUnlocked: Boolean get() = plans.optBoolean("everything_unlocked", true)
    /** Payments do not exist yet, so nobody can buy Plus. Everyone has it while everything_unlocked is true. */
    fun unlocked(feature: String): Boolean = everythingUnlocked || feature !in plusFeatures

    class Scam(val name: String, val words: List<String>, val advice: String)
    val scams: List<Scam>
        get() = data.optJSONArray("scam")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it).let { s -> Scam(s.getString("name"), strings(s.getJSONArray("words")), s.getString("advice")) } }
        }.orEmpty()
}
