package lab

import com.google.ai.edge.litertlm.*
import java.io.File

// L = worth keeping, B = should be skipped, N = neutral
val data = listOf(
 "L|3 stretches that fix back pain from sitting","B|He slapped his friend with a fish, wait till the end 😂","B|This politician betrayed us all, share if you are angry",
 "B|My new Lamborghini at 22, what is your excuse","L|How compound interest works, explained in 60 seconds","N|Evening walk by the lake with my old friends",
 "L|Easy paneer recipe in 10 minutes","B|Bhai ne to had kar di 🤣 comedy reel","L|SQL joins in one minute #dataengineer","B|POV: your crush sees you in class #fyp #viral",
 "L|Why the sky is blue, simple physics","B|She was cheating the whole time?? part 3","L|5 Excel shortcuts you need at work","B|Rate my outfit 1 to 10 💅 #baddie",
 "N|Sunset in Goa","L|How to file your ITR online step by step","B|Can you find the odd one out? 99% fail","L|What happens inside a black hole","B|Celebrity breakup drama, the full story",
 "N|My dog on his first birthday","B|Rich vs poor lifestyle, day in Dubai","L|Beginner push day workout with form tips","B|Dance challenge gone wrong","L|History of the Mughal empire in 90 seconds",
 "B|These people are ruining our country","N|New single out tomorrow","L|Interview question: reverse a linked list","B|Try not to laugh challenge 😂😂",
)
val cats = "teach, useful, funny, gossip, angry, showoff, other"
class V(val name: String, val config: () -> ConversationConfig, val prompt: (String) -> String, val read: (String) -> String?)
fun cfg(sys: String?, shots: List<Pair<String, String>> = emptyList(), max: Int = 8) = ConversationConfig(
    systemInstruction = sys?.let { Contents.of(it) },
    initialMessages = shots.flatMap { listOf(Message.user(it.first), Message.model(it.second)) },
    samplerConfig = SamplerConfig(1, 1.0, 0.0), maxOutputToken = max,
    thinkingConfig = ThinkingConfig(false), extraContext = mapOf("enable_thinking" to false))
fun word(map: Map<String, String>): (String) -> String? = { a -> val t = a.lowercase(); map.entries.filter { t.contains(it.key) }.minByOrNull { t.indexOf(it.key) }?.value }
val m7 = mapOf("teach" to "L", "useful" to "L", "funny" to "B", "gossip" to "B", "angry" to "B", "show" to "B", "other" to "N")
val ex = listOf("Learn guitar chords in 5 minutes" to "teach","Prank on my brother 😂" to "funny","Cheap healthy breakfast ideas" to "useful","Actor caught with new girlfriend" to "gossip",
  "Shame on them, make this viral!" to "angry","My luxury villa and cars" to "showoff","Rainy day in Mumbai" to "other","Python loops explained" to "teach","Meme compilation" to "funny","Best time to book train tickets" to "useful","Holi with family" to "other")
val variants = listOf(
 V("list-system", { cfg("Classify the caption. Answer with one word: $cats.") }, { "Caption: $it" }, word(m7)),
 V("shots-chat", { cfg("Classify each caption with one word: $cats.", ex.map { "Caption: ${it.first}" to it.second }) }, { "Caption: $it" }, word(m7)),
 V("shots-text", { cfg(null) }, { p -> "Classify each caption as one of: $cats.\n\n" + ex.joinToString("\n") { "Caption: ${it.first}\nClass: ${it.second}" } + "\nCaption: $p\nClass:" }, word(m7)),
 V("worth-chat", { cfg("Is the video educational or practical? Answer yes or no.", ex.map { "Video: ${it.first}" to if (it.second in listOf("teach", "useful")) "yes" else "no" }) }, { "Video: $it" }, word(mapOf("yes" to "L", "no" to "B"))),
)
class LabActivity : android.app.Activity() {
    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra("m")!!
        Thread { run(path) }.start()
    }
    private fun say(s: String) = s.lines().forEach { android.util.Log.i("LAB", it) }
    private fun run(path: String) {
        say("=== ${File(path).name} ${File(path).length() / 1_000_000} MB")
        try {
            Engine(EngineConfig(modelPath = path, backend = Backend.CPU(), maxNumTokens = 1024, cacheDir = cacheDir.path)).use { e ->
                e.initialize()
                val shots = variants.first { it.name == "shots-chat" }
                for (every in listOf(1, 4, 8, 14)) {
                    var hit = 0; var keep = 0; var skip = 0; var lost = 0; val times = mutableListOf<Long>(); val rows = mutableListOf<String>()
                    var chat: Conversation? = null; var used = 0
                    for (row in data.sortedBy { it.hashCode() }) {
                        val (want, text) = row.split("|", limit = 2); val t = System.currentTimeMillis()
                        if (chat == null || used >= every) { chat?.close(); chat = e.createConversation(shots.config()); used = 0 }
                        used++
                        val raw = runCatching { chat!!.sendMessage(shots.prompt(text)).toString() }.getOrElse { "ERR ${it.message?.take(60)}" }
                        times += System.currentTimeMillis() - t
                        val got = shots.read(raw)
                        if (got == want) hit++
                        if (want == "L" && got == "L") keep++
                        if (want == "B" && got == "B") skip++
                        if (want == "L" && got == "B") lost++
                        rows += "   $want->${got ?: "?"} [${raw.take(20)}] ${text.take(40)}"
                    }
                    chat?.close()
                    say("reuse $every: right $hit/28, good kept $keep/11, junk caught $skip/13, good skipped $lost, median ${times.sorted()[14]} ms, slowest ${times.max()} ms"); rows.forEach { say(it) }
                }
            }
        } catch (x: Throwable) { say("FAILED ${x.message?.take(300)}") }
        say("DONE")
    }
}
