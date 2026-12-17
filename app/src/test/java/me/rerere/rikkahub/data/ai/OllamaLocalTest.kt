package me.rerere.rikkahub.data.ai

import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class OllamaLocalTest {
    @Test fun rejectsRemoteAndInvalidTags() {
        assertTrue(localTag("qwen3:0.6b"))
        for (tag in listOf("name:cloud","name:7b-cloud","other.org/library/test","../../test","")) {
            assertFalse(localTag(tag))
        }
        assertFalse(buildJsonObject { put("remote_host", "https://example.org") }.localChatTag())
        assertFalse(buildJsonObject { put("remote_model", "name") }.localChatTag())
    }

    @Test fun syncKeepsCloudAndModelIdentity() {
        val cloud = ProviderSetting.OpenAI()
        val initial = listOf<ProviderSetting>(cloud).withLocalModels(listOf(Model(modelId = "test")))
        val next = initial.withLocalModels(listOf(Model(modelId = "test"), Model(modelId = "test")))
        assertSame(cloud, next.last())
        assertEquals(initial.first().models.single().id, next.first().models.single().id)
        assertEquals(2, next.size)
        assertFalse(next.withLocalModels(emptyList()).first().enabled)
    }

    @Test fun actualPullAndStream() = runBlocking {
        assumeTrue(System.getenv("CHATLLM_OLLAMA_TEST") == "1")
        val tag = "smollm2:135m"
        val progress = mutableListOf<OllamaProgress>()
        LocalOllama.pull(tag) { progress.add(it) }
        assertEquals("success", progress.last().status)
        val local = emptyList<ProviderSetting>().withLocalModels(LocalOllama.installed()).single() as ProviderSetting.OpenAI
        val model = local.models.single { it.modelId == tag }
        val provider = OpenAIProvider(OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .readTimeout(120, TimeUnit.SECONDS).build())
        val output = provider.streamText(local, listOf(UIMessage.user("What is the capital of France?")),
            TextGenerationParams(model = model, temperature = 0f, maxTokens = 32)).toList()
            .filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        assertTrue(output, output.isNotBlank())
        println("Ollama local response: $output")
    }
}
