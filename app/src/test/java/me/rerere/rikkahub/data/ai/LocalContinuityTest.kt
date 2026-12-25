package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.*
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.service.rangeStart
import org.junit.Assert.*
import org.junit.Test

class LocalContinuityTest {
    private fun step(cmd: String) = UIMessagePart.Tool("1", "workspace_shell", """{"command":"$cmd"}""",
        listOf(UIMessagePart.Text("""{"exitCode":0,"timedOut":false}""")), ToolApprovalState.Approved)

    @Test fun stopOnDenialErrorOrLimit() {
        val steps = listOf("pwd", "id -u", "git --version", "node --version").map(::step)
        assertTrue(canContinueLocal(steps.take(3)))
        assertFalse(canContinueLocal(steps))
        assertFalse(canContinueLocal(listOf(step("pwd"), step("pwd"))))
        assertFalse(canContinueLocal(listOf(step("pwd").copy(approvalState=ToolApprovalState.Denied()))))
        assertFalse(canContinueLocal(listOf(step("pwd").copy(output=listOf(UIMessagePart.Text("""{"exitCode":127}"""))))))
        assertEquals("pwd", shellHints(listOf(step("pwd"), step("echo private"))))
    }

    @Test fun retrievesScopedTopicAndFiltersSecret() {
        val hits = relevantMemory(listOf(
            MemoryFile("/profile.md", "Prefiero español", 1),
            MemoryFile("/topics.md", "Trabajo en ChatLLM", 2),
            MemoryFile("/api.md", "ChatLLM api_key=veryprivate", 3),
            MemoryFile("/misc.md", "océano", 4),
            MemoryFile("/chatllm.md", "x".repeat(337) + "api_key=example ChatLLM", 5)
        ), "¿Cómo va ChatLLM?")
        assertEquals(setOf("Prefiero español", "Trabajo en ChatLLM"), hits.toSet())
    }

    @Test fun githubAdvertisedResourceIsAcceptedWithoutBroadeningTrust() {
        assertEquals("https://api.githubcopilot.com/mcp", McpOAuthDiscoveryClient.canonicalResource(GITHUB_RESOURCE))
        assertFalse(isGitHubMcp("https://api.githubcopilot.com/mcp/other"))
        assertFalse(isGitHubMcp("https://api.githubcopilot.com.example.org/mcp"))
        assertFalse(validPublicClient("https://example.org/client.json?token=secret", true))
        assertTrue(validPublicClient("client-123", false))
        assertFalse(validPublicClient("https://example.org/client.json", false))
    }

    @Test fun partialFilesRestartOnFullBodyAndRejectWrongRange() {
        assertEquals(0L, rangeStart(200, null, 15, 30))
        assertEquals(15L, rangeStart(206, "bytes 15-29/30", 15, 30))
        assertThrows(IllegalArgumentException::class.java) { rangeStart(206, "bytes 14-29/30", 15, 30) }
    }
}
