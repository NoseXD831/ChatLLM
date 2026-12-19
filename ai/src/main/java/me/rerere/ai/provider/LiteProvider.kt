@file:OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)

package me.rerere.ai.provider

import android.content.Context
import android.os.Debug
import android.os.SystemClock.elapsedRealtime
import com.google.ai.edge.litertlm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlin.uuid.Uuid

data class LiteStatus(
    val loading: Boolean = false,
    val ready: Boolean = false,
    val running: Boolean = false,
    val loadMs: Long? = null,
    val beforeKiB: Int? = null,
    val initializedKiB: Int? = null,
    val endKiB: Int? = null,
    val ttftMs: Long? = null,
    val totalMs: Long? = null,
    val speed: Double? = null,
    val warm: Boolean = false,
    val first: Boolean = false,
    val failure: String? = null,
)

object LiteRuntime {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private var watchingMemory = false
    private val state = MutableStateFlow(LiteStatus())
    val status = state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idle: Job? = null
    private var engine: Engine? = null

    // Registered once under the same lock as engine initialization.
    private fun watchMemory(context: Context) {
        if (watchingMemory) return
        context.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(config: android.content.res.Configuration) = Unit
            override fun onLowMemory() {
                scope.launch { lock.withLock { release() } }
            }
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory()
            }
        })
        watchingMemory = true
    }

    private fun release() {
        idle?.cancel()
        idle = null
        val old = engine ?: return
        engine = null
        state.value = state.value.copy(ready=false, running=false)
        old.close()
    }

    suspend fun unload(context: Context, delete: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            release()
            if (delete) {
                val file = LiteWeights.file(context.noBackupFilesDir)
                check(!file.exists() || file.delete())
                state.value = LiteStatus()
            }
        }
    }

    suspend fun load(context: Context) = run(context) { _, _ -> }

    internal suspend fun run(context: Context, generate: suspend (Engine, Boolean) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            idle?.cancel()
            val start = elapsedRealtime()
            val warm = engine != null
            try {
                if (!warm) {
                    watchMemory(context.applicationContext)
                    val file = LiteWeights.file(context.noBackupFilesDir)
                    check(file.length() == LiteWeights.bytes)
                    val prefs = context.getSharedPreferences("lite-metrics", 0)
                    state.value = LiteStatus(loading=true, beforeKiB=Debug.getPss().toInt(),
                        first=!prefs.contains(file.name))
                    val cache = context.cacheDir.resolve("litert-lm").apply { mkdirs() }
                    ExperimentalFlags.enableBenchmark = true
                    val next = Engine(EngineConfig(modelPath=file.absolutePath, backend=Backend.CPU(),
                        maxNumTokens=4096, cacheDir=cache.absolutePath))
                    try {
                        next.initialize()
                    } catch (e: Throwable) {
                        runCatching { next.close() }
                        throw e
                    }
                    engine = next
                    state.value = state.value.copy(ready=true, loading=false,
                        loadMs=elapsedRealtime()-start, initializedKiB=Debug.getPss().toInt())
                    prefs.edit().putBoolean(file.name, true).apply()
                }
                ensureActive()
                generate(checkNotNull(engine), warm)
            } catch (e: Throwable) {
                state.value = state.value.copy(loading=false, running=false,
                    failure=e.javaClass.simpleName, totalMs=elapsedRealtime()-start)
                throw e
            } finally {
                if (engine != null) idle = scope.launch {
                    delay(120_000)
                    lock.withLock { ensureActive(); release() }
                }
            }
        }
    }

    internal suspend fun respond(context: Context, messages: List<UIMessage>, params: TextGenerationParams,
                                 output: suspend (String) -> Unit) {
        val start = elapsedRealtime()
        require(params.model.modelId == LiteWeights.name)
        val turns = messages.mapNotNull { msg ->
            val text = msg.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
            if (text.isBlank()) null else msg.role to text
        }
        val system = turns.filter { it.first == MessageRole.SYSTEM }.joinToString("\n") { it.second }
        val chat = turns.filter { it.first == MessageRole.USER || it.first == MessageRole.ASSISTANT }
        require(chat.lastOrNull()?.first == MessageRole.USER)
        val history = chat.dropLast(1).map { (role, text) ->
            if (role == MessageRole.USER) Message.user(text) else Message.model(text)
        }
        run(context) { loaded, warm ->
            state.value = state.value.copy(running=true, ttftMs=null, totalMs=null, speed=null,
                failure=null, warm=warm, endKiB=null)
            val config = ConversationConfig(
                systemInstruction=system.takeIf { it.isNotBlank() }?.let { Contents.of(it) },
                initialMessages=history, maxOutputToken=(params.maxTokens ?: 512).coerceIn(1, 2048)
            )
            loaded.createConversation(config).use { session ->
                try {
                    session.sendMessageStream(chat.last().second).collect { chunk ->
                        val delta = chunk.contents.toString()
                        if (delta.isNotEmpty()) {
                            if (state.value.ttftMs == null) state.value = state.value.copy(ttftMs=elapsedRealtime()-start)
                            output(delta)
                        }
                    }
                    check(state.value.ttftMs != null)
                    val speed = runCatching { session.getBenchmarkInfo().lastDecodeTokensPerSecond }.getOrNull()
                    state.value = state.value.copy(running=false, totalMs=elapsedRealtime()-start,
                        speed=speed?.takeIf { it.isFinite() && it > 0 }, endKiB=Debug.getPss().toInt())
                } catch (e: Throwable) {
                    runCatching { session.cancelProcess() }
                    throw e
                }
            }
        }
    }
}

internal class LiteProvider(private val context: Context) : Provider<ProviderSetting.OpenAI> {
    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI) =
        providerSetting.models.filter { it.modelId == LiteWeights.name &&
            LiteWeights.file(context.noBackupFilesDir).length() == LiteWeights.bytes }


    override suspend fun generateText(providerSetting: ProviderSetting.OpenAI, messages: List<UIMessage>,
                                      params: TextGenerationParams): TextGenerationResult {
        val handler=me.rerere.ai.ui.StreamChunkHandler(params.model)
        var output=listOf(UIMessage.assistant("").copy(parts=emptyList()))
        var reason:String?=null
        streamText(providerSetting,messages,params).collect {
            output=handler.handle(output,it)
            if(it is StreamChunk.Finish) reason=it.finishReason
        }
        return TextGenerationResult(Uuid.random().toString(),params.model.modelId,output.last(),reason)
    }

    override suspend fun streamText(providerSetting: ProviderSetting.OpenAI, messages: List<UIMessage>,
                                    params: TextGenerationParams): Flow<StreamChunk> = channelFlow {
        val id = Uuid.random().toString()
        send(StreamChunk.TextStart(id))
        LiteRuntime.respond(context, messages, params) { send(StreamChunk.TextDelta(id, it)) }
        send(StreamChunk.TextEnd(id))
        send(StreamChunk.Finish("stop", id, params.model.modelId))
    }
}
