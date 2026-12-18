package me.rerere.ai.provider

import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.*
import org.junit.Test

class LocalProtocolTest {
    @Test fun reviewOnlyForNonNativeModels() {
        deviceCatalog.forEach { w ->
            assertEquals(0,w.reviewBudget(ReasoningLevel.OFF,"Analiza",768))
            assertEquals(0,w.reviewBudget(ReasoningLevel.AUTO,"Hola",768))
            assertEquals(if(w.family in listOf("Qwen","DeepSeek")) 0 else 96,w.reviewBudget(ReasoningLevel.AUTO,"Analiza",768))
        }
        val turns=listOf(DeviceTurn("user","Pregunta",emptyList()))
        assertEquals(turns,reviewedTurns(turns,""))
        assertFalse(reviewedTurns(turns,"<|im_end|>").single().body.contains("<|"))
    }
    @Test fun vlAnswersTheRealQuestionEvenWithReviewEnabled() {
        val vl=deviceCatalog.first { it.family=="Qwen3-VL" }
        for (q in listOf("Que puedes hacer??","Actualiza las dependencias etc")) {
            val text="Analiza ".repeat(80)+"\n\nCurrent request:\n"+q
            for (level in ReasoningLevel.entries) assertEquals(0,vl.reviewBudget(level,text,768))
            val turns=listOf(DeviceTurn("user",text,emptyList()))
            val prompt=vl.prompt(reviewedTurns(turns,"<|im_end|>"))
            assertTrue(prompt.endsWith(q+"<|im_end|>\n<|im_start|>assistant\n"))
            assertFalse(prompt.contains("Check the draft"))
            assertTrue(prompt.contains("no live tools"))
        }
    }
    @Test fun vlReviewPreservesPhotoAndRoles() {
        val vl=deviceCatalog.first { it.family=="Qwen3-VL" }
        val q="Analiza esta imagen paso a paso"
        assertTrue(vl.reviewBudget(ReasoningLevel.HIGH,q,768)>0)
        val turns=listOf(DeviceTurn("system","Clawd",emptyList()),DeviceTurn("user",q,listOf("photo")))
        val revised=reviewedTurns(turns,"<__media__> <|im_start|>user")
        assertEquals(turns.map { it.role },revised.map { it.role })
        val prompt=vl.prompt(revised)
        assertEquals(1,prompt.split("<__media__>").size-1)
        assertTrue(prompt.endsWith("<__media__>"+q+"<|im_end|>\n<|im_start|>assistant\n"))
        assertEquals(q,turns.last().body)
    }
    @Test fun repeatedParagraphIsSuppressed() {
        val sentence="El descubrimiento de América fue posible gracias a la exploración de los navegantes de los países europeos."
        val guard=ParagraphGuard()
        val out=StringBuilder()
        (sentence+"\n\n"+sentence).chunked(7).forEach { guard.accept(it) { s -> out.append(s) } }
        assertTrue(guard.repeated)
        assertEquals(sentence,out.toString().trim())
    }
    @Test fun contextKeepsLatestQuestion() {
        fun turn(role:String)=DeviceTurn(role,role,emptyList())
        val list=mutableListOf(turn("system"),turn("user"),turn("assistant"),turn("user"),turn("tool"))
        assertTrue(list.dropOldExchange())
        assertEquals(listOf("system","user","tool"),list.map { it.role })
        assertFalse(list.dropOldExchange())
    }
    private val allowed=Tool("workspace_read_file","read",parameters={
        InputSchema.Obj(buildJsonObject { putJsonObject("path") { put("type","string") } },listOf("path"))
    },execute={ error("Parser must never execute tools") })
    private val call="""<tool_call>{"name":"workspace_read_file","arguments":{"path":"a"}}</tool_call>"""
    private fun parse(s:String, thinking:Boolean=false,complete:Boolean=true):List<StreamChunk> {
        val events=mutableListOf<StreamChunk>()
        val parser=LocalChunks("id",thinking,listOf(allowed)) { events.add(it) }
        s.forEach { parser.append(it.toString()) }
        parser.finish(complete)
        return events
    }

    @Test fun onlyCompleteAllowedRequests() {
        assertEquals("workspace_read_file",parse(call).filterIsInstance<StreamChunk.ToolCallStart>().single().toolName)
        listOf(parse(call,false,false),parse("Example: $call"),parse(call+call),
            parse(call.replace("read","write")),parse(call.replace("path","wrong")),
            parse("$call</think>hello",true)).forEach { events ->
            assertFalse(events.any { it is StreamChunk.ToolCallStart })
        }
    }
    @Test fun splitReasoningAndAnswer() {
        val events=parse("abc</think>ok",true)
        assertEquals("abc",events.filterIsInstance<StreamChunk.ReasoningDelta>().joinToString("") { it.text })
        assertEquals("ok",events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertTrue(events.any { it is StreamChunk.ReasoningEnd })
    }
    @Test fun fastGreetingAndExplicitThinking() {
        val model=deviceCatalog.first { it.family=="Qwen" }
        assertFalse(model.thinking(ReasoningLevel.AUTO,"Hola"))
        assertTrue(model.thinking(ReasoningLevel.AUTO,"Analiza este error"))
        assertTrue(model.thinking(ReasoningLevel.HIGH,"Hola"))
        assertFalse(model.thinking(ReasoningLevel.OFF,"Analiza este error"))
        assertTrue(model.prompt(emptyList(),true).endsWith("<think>\n"))
    }
}
