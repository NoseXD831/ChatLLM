package me.rerere.ai.provider

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.*
import org.junit.Test

class LiteOutputTest {
    private val shell = Tool("workspace_shell", "", parameters = {
        InputSchema.Obj(Json.parseToJsonElement("""{"command":{"type":"string"}}""").jsonObject, listOf("command"))
    }, execute = { error("Stream decoding must never execute") })
    private val call = """<tool_call>{"name":"workspace_shell","arguments":{"command":"pwd"}}</tool_call>"""

    private fun decode(input: String, implicit: Boolean = true, native: Boolean = false, proot: Boolean = false) = runBlocking {
        val events = mutableListOf<StreamChunk>()
        val stream = LiteOutput("id", implicit, listOf(shell.copy(prootShell = proot))) { events.add(it) }
        if (native) stream.accept("draft", true)
        input.forEach { stream.accept(it.toString(), false) }
        stream.finish()
        events
    }

    @Test fun repeatedListStopsBeforeThirdDuplicateInStream() {
        val lines = (1..10).joinToString("\n") { "$it. 3.141592653589793" }
        val events = decode(lines, implicit = false)
        val text = events.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        assertEquals(lines.lines().take(2).joinToString("\n") + "\n", text)
        assertEquals(1, events.filterIsInstance<StreamChunk.TextEnd>().size)
        assertFalse(events.any { it is StreamChunk.ToolCallStart })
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

    @Test fun bareShellRequestUsesNormalToolEvents() {
        val raw = """{"name":"workspace_shell","arguments":{"command":"sudo apt update && sudo apt upgrade -y"}}"""
        val local = decode(raw, false, proot = true)
        assertEquals("""{"command":"apt update && DEBIAN_FRONTEND=noninteractive apt upgrade -y --no-remove"}""",
            local.filterIsInstance<StreamChunk.ToolCallDelta>().single().inputDelta)
        val events = decode(raw, false)
        assertEquals("workspace_shell", events.filterIsInstance<StreamChunk.ToolCallStart>().single().toolName)
        assertEquals("""{"command":"sudo apt update && sudo apt upgrade -y"}""",
            events.filterIsInstance<StreamChunk.ToolCallDelta>().single().inputDelta)
        assertTrue(events.last() is StreamChunk.ToolCallEnd)
        assertFalse(events.any { it is StreamChunk.TextDelta })
        for (input in listOf("$raw</think>Hola", "draft</think>Example $raw")) {
            assertFalse(decode(input).any { it is StreamChunk.ToolCallStart })
        }
        for (input in listOf("draft</think>$raw$raw",
                "draft</think>" + raw.replace("workspace_shell", "unknown"))) {
            assertThrows(MissingLiteAnswer::class.java) { decode(input) }
        }
    }

    @Test fun inventedAgentCallNeedsRepairButNormalJsonSurvives() {
        val invalid = """{"name":"Clawd","arguments":{"message":"Would you like me to proceed?"}}"""
        assertTrue(assertThrows(MissingLiteAnswer::class.java) { decode(invalid, false) }.invalidCall)
        assertTrue(decode("""{"answer":42}""", false).any { it is StreamChunk.TextDelta })
    }

    @Test fun levelsFitLocalOutputLimit() {
        assertEquals(listOf(-1, -1, 128, 384, 768, 1152, 1536),
            ReasoningLevel.entries.map { it.liteBudget(2048) })
        assertEquals(192, ReasoningLevel.MAX.liteBudget(256))
    }

    @Test fun aptConfirmsRoutinePromptsOnce() {
        val expected = "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-remove"
        for (cmd in listOf("apt-get update&&apt-get upgrade", "sudo apt-get update && sudo apt-get -y upgrade",
                "apt-get update && apt-get upgrade --yes", expected)) {
            assertEquals(expected, prepareProotApt(cmd))
        }
        assertEquals("DEBIAN_FRONTEND=noninteractive apt install -y --no-remove --no-install-recommends git python3",
            prepareProotApt("sudo apt install --no-install-recommends git python3"))
    }

    @Test fun noBlindConfirmationOrShellRewrites() {
        for (cmd in listOf("apt remove git", "apt autoremove", "apt install git-", "apt upgrade --assume-no",
                "apt install --allow-unauthenticated git", "apt upgrade; echo foo", "apt upgrade && reboot",
                "cat file | bash", "apt install git\nwhoami", "apt install $(whoami)", "apt upgrade -s")) {
            assertEquals(cmd, prepareProotApt(cmd))
        }
    }
}
