package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertTrue
import org.junit.Test
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.Tool

class LitePromptTest {
    @Test fun spanishGuideSetsLanguageAndLimits() {
        val guide = liteReplyGuide(true)
        assertTrue(guide.contains("en español"))
        assertTrue(guide.contains("No tienes acceso a archivos, terminal"))
    }

    @Test fun englishGuideSetsLanguageAndLimits() {
        val guide = liteReplyGuide(false)
        assertTrue(guide.contains("in English"))
        assertTrue(guide.contains("no access to files"))
    }

    @Test fun localToolSubsetAlwaysRequiresReview() {
        val tools = listOf("workspace_shell", "workspace_read_file", "unrelated").map {
            Tool(it, "", execute = { error("Approval must precede execution") })
        }.liteTools()
        assertTrue(tools.size == 2)
        assertTrue(tools.all { it.needsApproval(JsonObject(emptyMap())) })
        val guide = liteReplyGuide(true, tools)
        assertTrue("workspace_shell" in guide && "unrelated" !in guide)
        assertTrue("workspace_shell" !in liteReplyGuide(true, tools, afterTool = true))
    }

    @Test fun onlyOneApprovedSuccessfulCheckCanContinue() {
        val check = UIMessagePart.Tool("id", "workspace_shell", """{"command":"id -u && command -v apt-get"}""",
            listOf(UIMessagePart.Text("""{"exitCode":0,"timedOut":false}""")), ToolApprovalState.Approved)
        assertTrue(canContinueLiteCheck(listOf(check)))
        assertTrue(!canContinueLiteCheck(listOf(check, check)))
        assertTrue(!canContinueLiteCheck(listOf(check.copy(approvalState = ToolApprovalState.Denied()))))
        assertTrue(!canContinueLiteCheck(listOf(check.copy(input = """{"command":"apt-get upgrade"}"""))))
        assertTrue(!canContinueLiteCheck(listOf(check.copy(output = listOf(
            UIMessagePart.Text("""{"exitCode":1,"timedOut":false}"""))))))
    }
}
