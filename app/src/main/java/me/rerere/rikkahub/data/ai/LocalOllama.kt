package me.rerere.rikkahub.data.ai

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlin.uuid.Uuid
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource

internal const val OLLAMA_HOST_LOCAL = "http://127.0.0.1:11434"
private val providerId = Uuid.parse("cc16dd8a-5147-44ca-9894-a5f0288bdccb")

internal fun localTag(name: String): Boolean =
    name.length <= 128 && name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*(?::[A-Za-z0-9][A-Za-z0-9._-]*)?")) &&
        !name.contains("cloud", ignoreCase = true)

internal fun JsonObject.localChatTag(): Boolean =
    listOf("remote_model", "remote_host").all { this[it]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }

internal data class OllamaProgress(val status: String, val fraction: Float? = null)
internal class OllamaFailure(val status: Int = 0) : IOException()

internal fun List<ProviderSetting>.withLocalModels(available: List<Model>): List<ProviderSetting> {
    val old = firstOrNull { it.id == providerId }
    val models = available.distinctBy { it.modelId }.map { entry ->
        old?.models?.firstOrNull { it.modelId == entry.modelId }?.let {
            entry.copy(id = it.id, displayName = it.displayName)
        } ?: entry
    }
    if (old == null && models.isEmpty()) return this
    val provider = ProviderSetting.OpenAI(
        id = providerId, name = "Ollama · Local", baseUrl = "$OLLAMA_HOST_LOCAL/v1",
        apiKey = "ollama", models = models, enabled = models.isNotEmpty()
    )
    return if (old == null) listOf(provider) + this else map { if (it.id == providerId) provider else it }
}

internal object LocalOllama {
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.MINUTES).build()

    private suspend fun <T> request(path: String, body: JsonObject? = null, parse: (BufferedSource) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url("$OLLAMA_HOST_LOCAL/api/$path").apply {
                if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
            }.build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw OllamaFailure(it.code)
                            parse(it.body.source())
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }

    private fun document(source: BufferedSource): JsonObject {
        if (source.request(8L * 1024 * 1024)) throw OllamaFailure()
        return Json.parseToJsonElement(source.readUtf8()).jsonObject
    }

    suspend fun installed(): List<Model> {
        val tags = request("tags", parse = ::document).getValue("models").jsonArray
        return tags.mapNotNull { item ->
            val tag = item.jsonObject
            val name = tag.getValue("name").jsonPrimitive.content
            if (!localTag(name) || !tag.localChatTag()) return@mapNotNull null
            val info = request("show", buildJsonObject { put("model", name) }, ::document)
            val caps = info["capabilities"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            if (!info.localChatTag() || "completion" !in caps) return@mapNotNull null
            Model(modelId = name, displayName = name, contextLength = 4096,
                inputModalities = if ("vision" in caps) listOf(Modality.TEXT, Modality.IMAGE) else listOf(Modality.TEXT),
                abilities = if ("tools" in caps) listOf(ModelAbility.TOOL) else emptyList())
        }
    }

    suspend fun pull(tag: String, progress: (OllamaProgress) -> Unit) {
        require(localTag(tag))
        request("pull", buildJsonObject { put("model", tag); put("stream", true) }) { source ->
            var success = false
            while (!source.exhausted()) {
                val line = source.readUtf8LineStrict(65536L)
                if (line.isBlank()) continue
                val event = Json.parseToJsonElement(line).jsonObject
                if ("error" in event) throw OllamaFailure()
                val status = event.getValue("status").jsonPrimitive.content
                val total = event["total"]?.jsonPrimitive?.longOrNull
                val done = event["completed"]?.jsonPrimitive?.longOrNull
                val fraction = if (total != null && total > 0 && done != null)
                    (done.toFloat() / total).coerceIn(0f, 1f) else null
                progress(OllamaProgress(status, fraction))
                if (status == "success") { success = true; break }
            }
            if (!success) throw OllamaFailure()
        }
    }
}
