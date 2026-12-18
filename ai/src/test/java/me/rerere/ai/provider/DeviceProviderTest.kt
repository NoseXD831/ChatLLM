package me.rerere.ai.provider

import java.io.File
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DeviceProviderTest {
    @Test fun htpOnlyForValidatedFormat() {
        assertEquals(setOf("Qwen3-0.6B","Qwen3-1.7B"),deviceCatalog.filter { it.htpEligible() }.map { it.name }.toSet())
    }
    @Test fun quickTextRouting() {
        val q=deviceCatalog.first { it.family=="Qwen" && it.bytes<500000000L }
        val other=deviceCatalog.first { it.projector==null && it.family!="Qwen" }
        val choices=listOf(other,q,deviceCatalog.first { it.projector!=null })
        assertEquals(q, fastestText(choices,false) { 0f })
        assertEquals(other, fastestText(choices,false) { if(it==q) 3f else 9f })
        assertEquals(q, fastestText(choices,true) { if(it==q) 3f else 9f })
        assertNull(fastestText(listOf(other),true) { 0f })
    }
    @Test fun catalogUsesPinnedOfficialWeights() {
        for (w in deviceCatalog.flatMap { listOfNotNull(it,it.projector) }) {
            assertTrue(w.owner in setOf("unsloth","Qwen","ggml-org","mradermacher"))
            assertTrue(w.url.startsWith("https://huggingface.co/${w.owner}/"))
            assertTrue(w.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(w.hash.matches(Regex("[a-f0-9]{64}")))
        }
    }

    @Test fun modesAndFallback() {
        assertEquals(0,gpuLayers(Acceleration.AUTO,false))
        assertEquals(0,gpuLayers(Acceleration.CPU,false))
        assertEquals(12,gpuLayers(Acceleration.HYBRID,false))
        assertEquals(99,gpuLayers(Acceleration.GPU,false))
        Acceleration.entries.forEach { assertEquals(0,gpuLayers(it,true)) }
        assertEquals(10,deviceCatalog.map { it.name }.distinct().size)
        assertEquals(8,deviceCatalog.count { it.quant == "Q4_K_M" })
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

    @Test fun everyModelHasFourBitOption() {
        for (weight in deviceCatalog) {
            assertTrue(deviceCatalog.any {
                it.family == weight.family && it.size == weight.size && it.quant == "Q4_K_M"
            })
        }
    }

    @Test fun visualRequestUsesLatestUserPhotoAndQuestion() {
        val vl = deviceCatalog.first { it.family == "Qwen3-VL" }
        fun photo(url: String) = UIMessage.user("").copy(parts=listOf(
            UIMessagePart.Text("Previous chat\n\nCurrent request:\n"),
            UIMessagePart.Text("¿Qué ves aquí?"), UIMessagePart.Image(url)
        ))
        val turns = vl.turns(listOf(UIMessage.system("Eres Clawd."), photo("old"),
            UIMessage.assistant("Hola, soy Clawd."), photo("new"),
            UIMessage.assistant("").copy(parts=listOf(UIMessagePart.Image("generated")))))
        assertEquals(listOf("new"),turns.flatMap { it.images })
        val prompt = vl.prompt(turns)
        assertTrue(prompt.contains("Eres Clawd."))
        assertTrue(prompt.contains("describe the visible evidence"))
        assertEquals(1,prompt.split("<__media__>").size-1)
        assertTrue(prompt.endsWith("<__media__>¿Qué ves aquí?<|im_end|>\n<|im_start|>assistant\n"))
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
        // Repeat the same prompt with a populated KV cache, then change the prefix.
        suspend fun reply(prompt: String) = provider.generateText(setting,
            listOf(UIMessage.user(prompt)), TextGenerationParams(model=model,temperature=0f,maxTokens=32)
        ).message.toText()
        assertEquals(text,reply("What is 2 + 2?"))
        val different = reply("What is 3 + 5? Respond with just the number.")
        DeviceEngine { false }.releaseCpu()
        assertEquals(different,reply("What is 3 + 5? Respond with just the number."))
        assertTrue(text.isNotBlank())
        if (model.modelId.startsWith("Qwen3-")) {
            val thought = provider.streamText(setting, listOf(UIMessage.user("What is 2 + 2?")),
                TextGenerationParams(model=model,temperature=0f,maxTokens=128,
                    reasoningLevel=me.rerere.ai.core.ReasoningLevel.LOW)).toList()
            assertTrue(thought.any { it is StreamChunk.ReasoningDelta })
            assertTrue(thought.any { it is StreamChunk.ReasoningEnd })
            assertTrue(thought.any { it is StreamChunk.TextDelta })
        }
    }
}
