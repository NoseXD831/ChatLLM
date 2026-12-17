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
        for (w in deviceCatalog.flatMap { listOfNotNull(it,it.projector) }) {
            assertTrue(w.owner in setOf("unsloth","Qwen","ggml-org","mradermacher"))
            assertTrue(w.url.startsWith("https://huggingface.co/${w.owner}/"))
            assertTrue(w.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(w.hash.matches(Regex("[a-f0-9]{64}")))
        }
    }

    @Test fun modesAndFallback() {
        assertEquals(0,gpuLayers(Acceleration.CPU,false))
        assertEquals(12,gpuLayers(Acceleration.HYBRID,false))
        assertEquals(99,gpuLayers(Acceleration.GPU,false))
        Acceleration.entries.forEach { assertEquals(0,gpuLayers(it,true)) }
        assertEquals(9,deviceCatalog.map { it.name }.distinct().size)
        assertEquals(7,deviceCatalog.count { it.quant == "Q4_K_M" })
    }

    @Test fun visualAndTextTemplates() {
        val vl = deviceCatalog.first { it.family == "Qwen3-VL" }
        val image = listOf(DeviceTurn("user","Describe",listOf("file:///photo.jpg")))
        assertTrue(vl.prompt(image).contains("<__media__>Describe"))
        assertTrue(Modality.IMAGE in vl.model().inputModalities)
        assertEquals(3,deviceCatalog.count { it.projector != null })
        val deep = deviceCatalog.single { it.family=="DeepSeek" }
        assertFalse(Modality.IMAGE in deep.model().inputModalities)
        assertTrue(deep.prompt(deep.turns(listOf(UIMessage.user("Hi")))).startsWith("<｜User｜>Hi"))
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
