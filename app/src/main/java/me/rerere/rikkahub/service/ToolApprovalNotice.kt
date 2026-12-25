package me.rerere.rikkahub.service

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.AppScope
import androidx.core.app.NotificationCompat
import me.rerere.rikkahub.R
import me.rerere.rikkahub.conversationIntent
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.utils.NotificationUtil
import org.koin.java.KoinJavaComponent.getKoin
import java.security.MessageDigest
import kotlin.uuid.Uuid

internal data class ApprovalTarget(val callId: String, val name: String, val fingerprint: String)

internal fun Conversation.nextApproval(): ApprovalTarget? {
    for (message in currentMessages) {
        for (tool in message.getTools()) {
            if (!tool.isPending || tool.toolName == ASK_USER_TOOL_NAME) continue
            // The fingerprint binds approval to the exact arguments without exposing them in the Intent.
            val hash = MessageDigest.getInstance("SHA-256")
            for (part in listOf(id.toString(), assistantId.toString(), message.id.toString(),
                    tool.toolCallId, tool.toolName, tool.input)) {
                val bytes = part.toByteArray()
                hash.update(bytes.size.toString().toByteArray())
                hash.update(':'.code.toByte())
                hash.update(bytes)
            }
            return ApprovalTarget(tool.toolCallId, tool.toolName, hash.digest().toHexString())
        }
    }
    return null
}

internal object ToolApprovalNotice {
    private const val CHANNEL = "chat_tool_approval"
    private const val ID = 39
    private const val YES = "approve"
    private const val NO = "deny"
    private fun tag(chat: Uuid) = "approval-$chat"

    fun clear(context: Context, chat: Uuid) {
        context.getSystemService(NotificationManager::class.java).cancel(tag(chat), ID)
    }

    @SuppressLint("MissingPermission")
    fun update(context: Context, conversation: Conversation, assistant: String, enabled: Boolean) {
        val chat = conversation.id
        val target = if (enabled) conversation.nextApproval() else null
        if (target == null || !NotificationUtil.hasNotificationPermission(context)) {
            clear(context, chat)
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.permission_notices), NotificationManager.IMPORTANCE_HIGH))
        fun action(decision: String, label: Int): NotificationCompat.Action {
            val intent = Intent(context, ToolApprovalReceiver::class.java).apply {
                action = "$CHANNEL.${target.fingerprint}.$decision"
                putExtra("chat", chat.toString())
                putExtra("call", target.callId)
                putExtra("hash", target.fingerprint)
            }
            val pending = PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            return NotificationCompat.Action.Builder(0, context.getString(label), pending)
                .setAuthenticationRequired(true).build()
        }
        val open = PendingIntent.getActivity(context, chat.hashCode(),
            conversationIntent(context, chat.toString()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val name = assistant.ifBlank { "ChatLLM" }.take(55)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(context.getString(R.string.permission_requested, name))
            .setContentText(context.getString(R.string.permission_review, target.name.take(80)))
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(action(YES, R.string.permission_yes))
            .addAction(action(NO, R.string.permission_no))
            .build()
        manager.notify(tag(chat), ID, notification)
    }

    suspend fun respond(context: Context, intent: Intent) {
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        val chat = intent.getStringExtra("chat")?.let { Uuid.parseOrNull(it) } ?: return
        val call = intent.getStringExtra("call") ?: return
        val hash = intent.getStringExtra("hash") ?: return
        val approved = when (intent.action) {
            "$CHANNEL.$hash.$YES" -> true
            "$CHANNEL.$hash.$NO" -> false
            else -> return
        }
        val recorded = CompletableDeferred<Unit>()
        getKoin().get<ChatService>().handleToolApproval(
            chat,
            call,
            approved,
            notificationHash = hash,
            recorded = recorded
        )
        // The receiver can finish once the decision is saved. Generation continues in ChatService.
        withTimeoutOrNull(7000L) { recorded.await() }
    }
}

class ToolApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        getKoin().get<AppScope>().launch {
            try {
                ToolApprovalNotice.respond(context.applicationContext, intent)
            } finally {
                pending.finish()
            }
        }
    }
}
