package me.rerere.ai.provider

import java.io.File
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DeviceProviderTest {
    @Test fun catalogUsesPinnedOfficialWeights() {
        for (w in deviceCatalog) {
            assertTrue(w.url.startsWith("https://huggingface.co/Qwen/"))
            assertTrue(w.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(w.hash.matches(Regex("[a-f0-9]{64}")))
        }
    }

    @Test fun realDeviceStream() = runBlocking {
        val path = System.getenv("CHATLLM_WEIGHTS")
        assumeTrue(path != null)
        val provider = DeviceProvider(File(path!!))
        val setting = ProviderSetting.OpenAI(id=deviceId)
        val model = provider.listModels(setting).first()
        val events = provider.streamText(setting, listOf(UIMessage.user("What is 2 + 2?")),
            TextGenerationParams(model=model,temperature=0f,maxTokens=32)).toList()
        assertTrue(events.first() is StreamChunk.TextStart)
        assertTrue(events.last() is StreamChunk.Finish)
        val text = events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        println("Device reply: $text")
        assertTrue(text.isNotBlank())
    }
}
