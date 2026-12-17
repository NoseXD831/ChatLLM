package me.rerere.rikkahub.service

import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.withToolApproval
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class ApprovalNoticeTest {
    private val first = UIMessagePart.Tool("a", "workspace_shell", "private command",
        approvalState = ToolApprovalState.Pending)
    private val second = first.copy(toolCallId = "b", toolName = "mcp__github__list")
    private val message = UIMessage.assistant("").copy(parts = listOf(first, second))
    private val chat = Conversation(assistantId = Uuid.random(),
        messageNodes = listOf(MessageNode(messages = listOf(message))))

    @Test fun approvalThenRejection() {
        val notice = requireNotNull(chat.nextApproval())
        assertEquals("a", notice.callId)
        assertFalse(notice.toString().contains("private command"))
        val step = chat.withToolApproval("a", ToolApprovalState.Approved)!!
        assertEquals("b", step.nextApproval()?.callId)
        assertNull(step.withToolApproval("a", ToolApprovalState.Denied("no")))
        val done = step.withToolApproval("b", ToolApprovalState.Denied("no"))!!
        assertNull(done.nextApproval())
    }

    @Test fun changedArgumentsOrConversationInvalidateAction() {
        val changed = message.copy(parts = listOf(first.copy(input = "different")))
        val edited = chat.copy(messageNodes = listOf(MessageNode(messages = listOf(changed))))
        val hash = chat.nextApproval()!!.fingerprint
        assertNotEquals(hash, edited.nextApproval()!!.fingerprint)
        assertNotEquals(hash, chat.copy(id = Uuid.random()).nextApproval()!!.fingerprint)
    }

    @Test fun questionsAndInactiveBranchesStayUntouched() {
        val other = UIMessage.assistant("").copy(parts = listOf(first.copy(toolName = "ask_user")))
        val branch = chat.copy(messageNodes = listOf(MessageNode(messages = listOf(other, message))))
        assertNull(branch.nextApproval())
        val active = branch.copy(messageNodes = listOf(branch.messageNodes.first().copy(selectIndex = 1)))
        val updated = active.withToolApproval("a", ToolApprovalState.Approved)!!
        assertTrue(updated.messageNodes.first().messages.first().getTools().first().isPending)
    }
}
