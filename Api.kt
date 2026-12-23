import com.google.ai.edge.litertlm.*
import java.util.concurrent.CountDownLatch
/** The same calls as Talk.kt and LocalModel.kt. */
fun use(path: String, cache: String) {
    for (backend in listOf(Backend.GPU(), Backend.CPU(threadCount = 4))) {
        println(backend.name)
        val e = Engine(EngineConfig(modelPath = path, backend = backend, maxNumTokens = 4096, cacheDir = cache))
        e.initialize()
        val said = e.createConversation(ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0))).use { it.sendMessage("hi").toString() }
        val c: Conversation = e.createConversation(ConversationConfig(systemInstruction = Contents.of("x"), initialMessages = listOf(Message.user("a"), Message.model("b")),
            samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7), maxOutputToken = 220, thinkingConfig = ThinkingConfig(enableThinking = false), extraContext = mapOf("enable_thinking" to false), prefillPrefaceOnInit = true))
        val done = CountDownLatch(1)
        c.sendMessageAsync(said, object : MessageCallback {
            override fun onMessage(message: Message) { println(message.toString()) }
            override fun onDone() = done.countDown()
            override fun onError(throwable: Throwable) { done.countDown() }
        })
        c.cancelProcess(); c.close(); e.close()
    }
}
