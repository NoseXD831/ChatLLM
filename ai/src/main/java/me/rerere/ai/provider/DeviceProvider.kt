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

data class DeviceWeight(val size: String, val revision: String, val bytes: Long, val hash: String,
    val quant: String = "Q8_0", val owner: String = "Qwen",
    val family: String = "Qwen", val customBase: String? = null,
    val remote: String? = null, val projector: DeviceWeight? = null) {
    private val base = customBase ?: "Qwen3-${size}B"
    val name = if (quant == "Q8_0") base else "$base-$quant"
    val url = remote ?: "https://huggingface.co/$owner/$base-GGUF/resolve/$revision/$base-$quant.gguf"
    val total get() = bytes + (projector?.bytes ?: 0L)
    fun ready(dir: File): Boolean = file(dir).length() == bytes && projector?.ready(dir) != false
    fun model() = Model(abilities=when(family) {
        "Qwen" -> listOf(ModelAbility.TOOL,ModelAbility.REASONING)
        else -> listOf(ModelAbility.REASONING)
    },modelId=name,displayName=name,contextLength=4096,
        inputModalities=if (projector == null) listOf(Modality.TEXT) else listOf(Modality.TEXT, Modality.IMAGE))
    fun file(dir: File) = File(dir, "$name.gguf")
}

private fun visualQwen(size: String, revision: String, bytes: Long, hash: String,
    projBytes: Long, projHash: String): DeviceWeight {
    val base = "Qwen3VL-${size}B-Instruct"
    val dir = "https://huggingface.co/Qwen/Qwen3-VL-${size}B-Instruct-GGUF/resolve/$revision"
    return DeviceWeight(size,revision,bytes,hash,"Q4_K_M","Qwen","Qwen3-VL",base,
        "$dir/$base-Q4_K_M.gguf",DeviceWeight(size,revision,projBytes,projHash,
            customBase="mmproj-$base",remote="$dir/mmproj-$base-Q8_0.gguf"))
}

val deviceCatalog = listOf(
    visualQwen("2","52d6c8ffea26cc873ac5ad116f8631268d7eb503",1107409952,
        "089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae",
        445053216,"f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82"),
    visualQwen("4","1cd86afb9a95c410a6038ab3b40d8b578c892266",2497281664,
        "66358cb18bb6b3b1b6675aa412c7a88ef01d228f481184d13668e5201c730a0a",
        453974304,"30ba2c7dd3127a4561b6cba9d13d0f711c91bdb38742e2f56d73c8cb596bd06d"),
    DeviceWeight("0.5","932c5a3e9bd883fc99d6ee648527d6022440b234",303253984,
        "ca63f78fbbd90e3033de7559af52599275581e2e9ac13da489b14099c8292b20",
        "Q4_K_M","mradermacher","SmolVLM2","SmolVLM2-500M",
        "https://huggingface.co/mradermacher/SmolVLM2-500M-Video-Instruct-GGUF/resolve/932c5a3e9bd883fc99d6ee648527d6022440b234/SmolVLM2-500M-Video-Instruct.Q4_K_M.gguf",
        DeviceWeight("0.5","ccd7aae53bcb1997355c2f094959e72b3642ce17",108785184,
            "921dc7e259f308e5b027111fa185efcbf33db13f6e35749ddf7f5cdb60ef520b",owner="ggml-org",
            customBase="mmproj-SmolVLM2-500M",
            remote="https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/ccd7aae53bcb1997355c2f094959e72b3642ce17/mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf")),
    DeviceWeight("1.5","3cb4d15544a2a5e07439592b9a0965b6445fbd34",1117321312,
        "f3bdf9cf31dee4b57ae4e455a1cb0d01b5c2c1b50d72d3112141c195506c2840",
        "Q4_K_M","unsloth","DeepSeek","DeepSeek-R1-Distill-Qwen-1.5B"),
    DeviceWeight("0.36","391ed11137586e383b1be0fab9acf01d282c2e11",270590560,
        "16c7f1667fea34bacad196a57b548effcb37614db4ab5677a20c8c7b823b9e63",
        "Q4_K_M","unsloth","SmolLM2","SmolLM2-360M-Instruct"),
    DeviceWeight("0.6","50968a4468ef4233ed78cd7c3de230dd1d61a56b",396705472,
        "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a","Q4_K_M","unsloth"),
    DeviceWeight("1.7","d7f544eead698dbd1f15126ef60b45a1e1933222",1107409472,
        "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897","Q4_K_M","unsloth"),
    DeviceWeight("4","bc640142c66e1fdd12af0bd68f40445458f3869b",2497280256,
        "7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5","Q4_K_M"),
    DeviceWeight("0.6","23749fefcc72300e3a2ad315e1317431b06b590a",639446688,
        "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031"),
    DeviceWeight("1.7","90862c4b9d2787eaed51d12237eafdfe7c5f6077",1834426016,
        "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a")
)

class DeviceEngine(private val consume: (ByteArray) -> Boolean) {
    var tokens = 0
    var first = 0L
    var last = 0L
    fun onToken() {
        last = System.nanoTime()
        if (tokens++ == 0) first = last
    }
    external fun configure(threads:Int, compact:Boolean, budget:Int=0)
    external fun configureHtp(threads:Int,compact:Boolean,budget:Int)
    external fun generateHtp(file:String,prompt:ByteArray,limit:Int,temperature:Float):Int
    external fun releaseHtp()
    external fun testHtp():Int
    external fun htpReport():String
    external fun observedHtp():Boolean
    external fun setDspDirectory(path:String):Boolean
    external fun releaseCpu()
    external fun releaseVisual()
    external fun generateVisual(file: String, prompt: ByteArray, limit: Int, temperature: Float,
        projector: String, images: Array<ByteArray>): Int
    external fun generateVk(file: String, prompt: ByteArray, limit: Int, temperature: Float, layers: Int): Int
    fun emitBytes(bytes: ByteArray) = consume(bytes)
    external fun generate(file: String, prompt: ByteArray, limit: Int, temperature: Float): Int
}

enum class Acceleration { AUTO, CPU, GPU, HYBRID }

internal fun gpuLayers(mode: Acceleration, constrained: Boolean): Int = when {
    constrained || mode == Acceleration.AUTO || mode == Acceleration.CPU -> 0
    mode == Acceleration.GPU -> 99
    else -> 12
}

internal class DeviceProvider(private val dir: File, private val context: android.content.Context? = null) : Provider<ProviderSetting.OpenAI> {
    companion object {
        internal val lock = Mutex()
        private val maintenance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var eviction: Job? = null
        private val cleanup = DeviceEngine { false }
        private var loaded = false
        private var htpLoaded=false
        private var visualLoaded=false
        val resident=MutableStateFlow<String?>(null)
        fun reload(context:android.content.Context) {
            maintenance.launch {
                lock.withLock {
                    eviction?.cancel()
                    release()
                }
                val name=context.getSharedPreferences("offline-model",0).getString("pinned",null)
                deviceCatalog.find { it.name==name }?.let { prepareLocalText(context,it.model()) }
            }
        }

        internal fun prepare(weight:DeviceWeight, context:android.content.Context, active:()->Boolean) {
            if (resident.value==weight.name) return
            release()
            System.loadLibrary("chatllm")
            val config=profile(context,weight,false)
            val engine=DeviceEngine { active() }
            engine.configure(config.threads,config.compact)
            // Zero output tokens. No user messages enter the warm-up request.
            try {
                val dir=context.noBackupFilesDir
                val status=if (weight.projector!=null) {
                    System.loadLibrary("chatvision")
                    visualLoaded=true
                    engine.generateVisual(weight.file(dir).path,byteArrayOf(),0,0f,weight.projector.file(dir).path,emptyArray())
                } else {
                    loaded=true
                    engine.generate(weight.file(dir).path," ".encodeToByteArray(),0,0f)
                }
                if (status<0) release() else resident.value=weight.name
            } finally {
                eviction?.cancel()
                if (context.getSharedPreferences("offline-model",0).getString("pinned",null)!=weight.name) eviction=maintenance.launch {
                    delay(if (context.getSharedPreferences("offline-model",0).getBoolean("quickLocal",false)) 900_000L else 300_000L)
                    lock.withLock { ensureActive(); release() }
                }
            }
        }
        internal fun release() {
            if (loaded) cleanup.releaseCpu()
            if (htpLoaded) cleanup.releaseHtp()
            htpLoaded=false
            if (visualLoaded) cleanup.releaseVisual()
            visualLoaded=false
            resident.value=null
            loaded = false
        }
    }

    init {
        context?.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(config: android.content.res.Configuration) = Unit
            override fun onLowMemory() { maintenance.launch { lock.withLock { release() } } }
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory()
            }
        })
    }

    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI) =
        deviceCatalog.filter { it.ready(dir) }.map { weight ->
            providerSetting.models.firstOrNull { it.modelId == weight.name }
                ?: weight.model()
        }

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
        lock.withLock {
            val started = System.nanoTime()
            val weight = deviceCatalog.single { it.name == params.model.modelId }
            val file = weight.file(dir)
            check(weight.ready(dir)) { "Download ${weight.name} first" }
            System.loadLibrary("chatllm")
            eviction?.cancel()
            var retain = false
            val prefs = context?.getSharedPreferences("offline-model", 0)
            try {
                if (resident.value!=weight.name) release()
                val pinned=prefs?.getString("pinned",null)==weight.name
                val turns = weight.turns(messages)
                val images = turns.flatMap { it.images }.associateWith { requireNotNull(context).visualInput(it) }
                val id = Uuid.random().toString()
                val thinking=weight.family=="DeepSeek" || (params.maxTokens ?: 768) >= 16 && weight.thinking(params.reasoningLevel,turns.lastOrNull { it.role=="user" }?.body.orEmpty())
                val tools=if (weight.family=="Qwen") params.tools else emptyList()
                var instructions=tools.localInstructions()
                var chunks=LocalChunks(id,thinking,tools) { trySendBlocking(it).getOrThrow() }
                var repeated=false
                val engine=DeviceEngine { bytes ->
                    if (isActive && bytes.isNotEmpty()) {
                        val delta=bytes.decodeToString()
                        chunks.append(delta)
                        repeated=chunks.repeated
                    }
                    isActive && !repeated
                }
                val mode = if (pinned || prefs?.getBoolean("quickLocal",false)==true) Acceleration.CPU else Acceleration.entries.find { it.name == prefs?.getString("mode", "AUTO") } ?: Acceleration.CPU
                val hot = android.os.Build.VERSION.SDK_INT >= 29 &&
                    (context?.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus ?: 0) >= 3
                val ram = context?.let { android.app.ActivityManager.MemoryInfo() }
                if (ram != null) context?.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(ram)
                val compatible = android.os.Build.VERSION.SDK_INT >= 31 &&
                    context?.packageManager?.hasSystemFeature("android.hardware.vulkan.version", 0x402000) == true
                val constrained = !compatible || hot || ram == null || ram.lowMemory || ram.availMem < weight.bytes + 1000000000L
                if (ram?.lowMemory == true) {
                    release()
                    error(requireNotNull(context).getString(me.rerere.ai.R.string.device_memory_low))
                }
                var layers = gpuLayers(mode, thinking || tools.isNotEmpty() || constrained || weight.projector != null || weight.family == "DeepSeek")
                val limit = (params.maxTokens ?: 768).coerceIn(1,4096)
                val budget=weight.reviewBudget(params.reasoningLevel,turns.lastOrNull()?.body.orEmpty(),limit)
                var draft=""
                if (budget>0 && turns.lastOrNull()?.role=="user" && !hot) {
                    layers=0
                    val buffer=StringBuilder()
                    val reviewer=DeviceEngine { bytes ->
                        if (bytes.isNotEmpty()) buffer.append(bytes.decodeToString())
                        isActive
                    }
                    val source=weight.prompt(turns).encodeToByteArray()
                    val status=if (weight.projector!=null) {
                        System.loadLibrary("chatvision")
                        visualLoaded=true
                        reviewer.generateVisual(file.path,source,budget,0.2f,weight.projector.file(dir).path,
                            turns.flatMap { it.images }.map { images.getValue(it) }.toTypedArray())
                    } else {
                        val tuning=profile(context,weight,false)
                        reviewer.configure(tuning.threads,tuning.compact)
                        loaded=true
                        reviewer.generate(file.path,source,budget,0.2f)
                    }
                    ensureActive()
                    if (status>=0) draft=buffer.toString().trim()
                }
                var htp=weight.htpEligible() &&
                    !hot && ram!=null && ram.availMem>weight.bytes+1000000000L &&
                    Hexagon.enabled.value
                if (htp) layers=0
                if (layers>0 || htp!=htpLoaded) release()
                var result: Int
                do {
                    ensureActive()
                    val input = weight.prompt(reviewedTurns(turns,draft),thinking,instructions,params.reasoningLevel.effort).encodeToByteArray()
                    val outputLimit=if (draft.isEmpty()) limit else limit-budget
                    val temperature = if (images.isNotEmpty() && weight.family == "Qwen3-VL")
                        (params.temperature ?: 0.2f).coerceIn(0f,0.4f) else params.temperature ?: 0.6f
                    result = if (weight.projector != null) {
                        System.loadLibrary("chatvision")
                        visualLoaded=true
                        val media = turns.flatMap { it.images }.map { images.getValue(it) }.toTypedArray()
                        engine.generateVisual(file.path,input,outputLimit,temperature,weight.projector.file(dir).path,media)
                    } else if (htp) try {
                        System.loadLibrary("chathtp")
                        if (!engine.setDspDirectory(requireNotNull(context).applicationInfo.nativeLibraryDir)) -4
                        else {
                            engine.configureHtp(2,false,if (thinking) localBudget(params.reasoningLevel) else 0)
                            htpLoaded=true
                            engine.generateHtp(file.path,input,limit,temperature)
                        }
                    } catch (_: UnsatisfiedLinkError) { -4 }
                    else if (layers == 0) -4 else try {
                        System.loadLibrary("chatvk")
                        engine.generateVk(file.path,input,outputLimit,temperature,layers)
                    } catch (_: UnsatisfiedLinkError) { -4 }
                    // Never repeat a partially streamed answer.
                    if (weight.projector == null && (result == -4 || result == -1) && engine.tokens == 0) {
                        ensureActive()
                        if (htp) {
                            release()
                            Hexagon.disable()
                            htp=false
                        }
                        layers = 0
                        val tuning=profile(context,weight,hot)
                        engine.configure(tuning.threads,tuning.compact,if (thinking) localBudget(params.reasoningLevel) else 0)
                        loaded = true
                        result = engine.generate(file.path,input,outputLimit,temperature)
                    }
                    if (result == -2) {
                        check(engine.tokens==0)
                        if (draft.isNotEmpty()) draft=""
                        else if (instructions.isNotBlank()) {
                            instructions=""
                            chunks=LocalChunks(id,thinking,emptyList()) { trySendBlocking(it).getOrThrow() }
                        } else if (!turns.dropOldExchange()) {
                            val user=turns.indexOfLast { it.role=="user" }
                            val boundary="\n\nCurrent request:\n"
                            if (user>=0 && boundary in turns[user].body) {
                                turns[user]=turns[user].copy(body=turns[user].body.substringAfter(boundary))
                            } else error("4096 tokens: shorten the current message or system instructions")
                        }
                    }
                } while (result == -2)
                ensureActive()
                if (repeated && result==-3) result=1
                check(result >= 0) { "llama.cpp ($result)" }
                retain = (loaded || htpLoaded && Hexagon.enabled.value || visualLoaded && pinned) && !hot && (ram == null || ram.availMem > 900000000L)
                if (retain) resident.value=weight.name
                val ttft = if (engine.first > started) " · TTFT %.2f s".format((engine.first-started)/1e9) else ""
                val backend = (if (draft.isNotEmpty()) "2× " else "") + if (htp) { if(engine.observedHtp()) "HTP0 + CPU · MUL_MAT ✓" else "HTP0 · MUL_MAT ?" } else when (layers) { 0 -> "CPU"; 12 -> "CPU + Vulkan"; else -> "Vulkan" }
                val speed = if (engine.last > engine.first)
                    " · %.1f tok/s".format((engine.tokens - 1) * 1e9 / (engine.last - engine.first)) else ""
                prefs?.edit()?.putString("lastRun", "${weight.name} · $backend$ttft$speed")?.apply()
                val called=chunks.finish(result==0)
                send(StreamChunk.Finish(if(called) "tool_calls" else if (result == 1) "length" else "stop",id,weight.name))
            } finally {
                if (!retain) release()
                else if (prefs?.getString("pinned",null)!=weight.name) eviction = maintenance.launch {
                    delay(if (prefs?.getBoolean("quickLocal",false)==true) 900_000L else 300_000L)
                    lock.withLock { ensureActive(); release() }
                }
            }
        }
    }.flowOn(Dispatchers.IO)
}
