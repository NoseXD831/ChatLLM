package me.rerere.ai.provider

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.*
import org.junit.Test

class LocalWindowTest {
    @Test fun retainsRelevantAndRecentCompleteTurns() {
        val history = (0..60).flatMap { i -> listOf(
            MessageRole.USER to if (i == 0) "proyecto Ecuador" else "irrelevant $i",
            MessageRole.ASSISTANT to "context ".repeat(80)) }
        val window = localWindow("assistant", "Ecuador", history, 1200, true)
        assertTrue(window.history.size < history.size)
        assertEquals(history.first(), window.history.first())
        assertEquals(history.takeLast(2), window.history.takeLast(2))
        assertTrue(window.history.chunked(2).all { it.size == 2 && it.first().first == MessageRole.USER })
        assertEquals(1200, window.output)
    }

    @Test fun neverTruncatesCurrentRequestOrSchema() {
        assertThrows(IllegalArgumentException::class.java) {
            localWindow("", "あ".repeat(5000), emptyList(), 1024, true)
        }
    }

    @Test fun detectsLongSplitRepetition() {
        val loop = LoopGuard()
        val chunk = "Un párrafo largo que se repite sin aportar más información. "
        assertFalse(loop.repeats(chunk))
        assertFalse(loop.repeats(chunk))
        assertTrue(loop.repeats(chunk))
    }

    @Test fun typedMcpOnlyWithAuthorizedToolAndCorrectArgument() {
        val schema = InputSchema.Obj(Json.parseToJsonElement("""{"limit":{"type":"integer"}}""").jsonObject, listOf("limit"))
        val tool = Tool("mcp__docs__list", "", parameters = { schema }, execute = { error("Never run here") })
        fun request(arg: String, previous: Boolean = false) = runBlocking {
            val events = mutableListOf<StreamChunk>()
            val output = LiteOutput("test", false, listOf(tool)) { events += it }
            if (previous) output.previous = listOf(tool.name to Json.parseToJsonElement("""{"limit":4}"""))
            output.accept("""{"name":"mcp__docs__list","arguments":{"limit":$arg}}""", false)
            assertTrue(output.finish())
            assertTrue(events.single { it is StreamChunk.ToolCallStart } is StreamChunk.ToolCallStart)
        }
        request("4")
        assertThrows(MissingLiteAnswer::class.java) { request("\"4\"") }
        assertThrows(MissingLiteAnswer::class.java) { request("4", true) }
    }
}
