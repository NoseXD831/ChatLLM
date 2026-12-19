package me.rerere.ai.provider

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.*
import org.junit.Test

class LiteOutputTest {
    private val shell = Tool("workspace_shell", "", parameters = {
        InputSchema.Obj(Json.parseToJsonElement("""{"command":{"type":"string"}}""").jsonObject, listOf("command"))
    }, execute = { error("Stream decoding must never execute") })
    private val call = """<tool_call>{"name":"workspace_shell","arguments":{"command":"pwd"}}</tool_call>"""

    private fun decode(input: String, implicit: Boolean = true, native: Boolean = false) = runBlocking {
        val events = mutableListOf<StreamChunk>()
        val stream = LiteOutput("id", implicit, listOf(shell)) { events.add(it) }
        if (native) stream.accept("draft", true)
        input.forEach { stream.accept(it.toString(), false) }
        stream.finish()
        events
    }

    @Test fun splitCloseAndNoOpeningTag() {
        val events = decode("draft$call</think>\nHola")
        assertEquals("Hola", events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertEquals(1, events.filterIsInstance<StreamChunk.ReasoningEnd>().size)
        assertFalse(events.any { it is StreamChunk.ToolCallStart })
    }

    @Test fun explicitAndNativeChannels() {
        for (events in listOf(decode("<think>draft</think>Hola", false), decode("Hola", native = true))) {
            assertEquals("draft", events.filterIsInstance<StreamChunk.ReasoningDelta>().joinToString("") { it.text })
            assertEquals("Hola", events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        }
    }

    @Test fun onlyStandaloneAuthorizedCalls() {
        assertEquals("workspace_shell", decode("draft</think>$call").filterIsInstance<StreamChunk.ToolCallStart>().single().toolName)
        for (value in listOf(call + call, call.replace("command","other"), call.replace("workspace_shell","unknown"))) {
            assertThrows(MissingLiteAnswer::class.java) { decode(value, false) }
        }
    }

    @Test fun endMarkerStopsFakeTurns() {
        val events = decode("Hola<|endoftext|>Human: $call", false)
        assertEquals("Hola", events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertFalse(events.any { it is StreamChunk.ToolCallStart })
        assertFalse(decode("example $call", false).any { it is StreamChunk.ToolCallStart })
        assertThrows(MissingLiteAnswer::class.java) { decode("draft<|endoftext|>Human: $call") }
        assertThrows(MissingLiteAnswer::class.java) { decode("", native = true) }
    }

    @Test(expected = IllegalStateException::class)
    fun incompleteThoughtCannotBecomeAnswer() {
        decode("draft$call")
    }
}
