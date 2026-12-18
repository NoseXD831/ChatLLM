package me.rerere.ai.provider

import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.*
import org.junit.Test

class LocalProtocolTest {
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
