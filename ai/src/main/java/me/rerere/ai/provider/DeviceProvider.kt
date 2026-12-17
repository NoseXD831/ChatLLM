package me.rerere.ai.provider

import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage

val deviceId = Uuid.parse("c49379e0-591c-4404-82f9-42082041bcb6")

data class DeviceWeight(val size: String, val revision: String, val bytes: Long, val hash: String) {
    val name = "Qwen3-${size}B"
    val url = "https://huggingface.co/Qwen/$name-GGUF/resolve/$revision/$name-Q8_0.gguf"
    fun file(dir: File) = File(dir, "$name.gguf")
}

val deviceCatalog = listOf(
    DeviceWeight("0.6","23749fefcc72300e3a2ad315e1317431b06b590a",639446688,
        "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031"),
    DeviceWeight("1.7","90862c4b9d2787eaed51d12237eafdfe7c5f6077",1834426016,
        "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a")
)

class DeviceEngine(private val consume: (ByteArray) -> Boolean) {
    fun emitBytes(bytes: ByteArray) = consume(bytes)
    external fun generate(file: String, prompt: ByteArray, limit: Int, temperature: Float): Int
}

internal class DeviceProvider(private val dir: File) : Provider<ProviderSetting.OpenAI> {
    companion object { private val lock = Mutex() }

    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI) =
        deviceCatalog.filter { it.file(dir).length() == it.bytes }.map { weight ->
            providerSetting.models.firstOrNull { it.modelId == weight.name }
                ?: Model(modelId = weight.name, displayName = weight.name, contextLength = 4096)
        }

    override suspend fun generateText(providerSetting: ProviderSetting.OpenAI, messages: List<UIMessage>,
                                      params: TextGenerationParams): TextGenerationResult {
        val text = StringBuilder()
        var reason: String? = null
        streamText(providerSetting, messages, params).collect {
            if (it is StreamChunk.TextDelta) text.append(it.text)
            if (it is StreamChunk.Finish) reason = it.finishReason
        }
        return TextGenerationResult(Uuid.random().toString(),params.model.modelId,UIMessage.assistant(text.toString()),reason)
    }

    override suspend fun streamText(providerSetting: ProviderSetting.OpenAI, messages: List<UIMessage>,
                                    params: TextGenerationParams): Flow<StreamChunk> = channelFlow {
        lock.withLock {
            val weight = deviceCatalog.single { it.name == params.model.modelId }
            val file = weight.file(dir)
            check(file.length() == weight.bytes) { "Download ${weight.name} first" }
            System.loadLibrary("chatllm")
            val turns = messages.mapNotNull { msg ->
                val body = msg.toText().replace("<|", "< |").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val role = msg.role.name.lowercase()
                "<|im_start|>$role\n$body<|im_end|>\n"
            }.toMutableList()
            val id = Uuid.random().toString()
            send(StreamChunk.TextStart(id))
            val engine = DeviceEngine { bytes ->
                isActive && (bytes.isEmpty() || trySendBlocking(StreamChunk.TextDelta(id,bytes.decodeToString())).isSuccess)
            }
            var result: Int
            do {
                ensureActive()
                val prompt = turns.joinToString("") + "<|im_start|>assistant\n<think>\n\n</think>\n\n"
                result = engine.generate(file.path,prompt.encodeToByteArray(),
                    (params.maxTokens ?: 768).coerceIn(1,4096),params.temperature ?: 0.6f)
                if (result == -2) {
                    val index = turns.indexOfFirst { !it.startsWith("<|im_start|>system") }
                    check(index in 0 until turns.lastIndex) { "Context exceeds 4096 tokens" }
                    turns.removeAt(index)
                }
            } while (result == -2)
            ensureActive()
            check(result >= 0) { "llama.cpp ($result)" }
            send(StreamChunk.TextEnd(id))
            send(StreamChunk.Finish(if (result == 1) "length" else "stop",id,weight.name))
        }
    }.flowOn(Dispatchers.IO)
}
