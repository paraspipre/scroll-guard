import com.google.ai.edge.litertlm.*
fun media(path: String, img: ByteArray, wav: ByteArray): String {
    val e = Engine(EngineConfig(modelPath = path, backend = Backend.GPU(), visionBackend = Backend.GPU(), audioBackend = Backend.CPU(), maxNumTokens = 4096, maxNumImages = 1)); e.initialize()
    return e.createConversation(ConversationConfig()).use { it.sendMessage(Contents.of(Content.ImageBytes(img), Content.AudioBytes(wav), Content.Text("what is this"))).toString() }
}
