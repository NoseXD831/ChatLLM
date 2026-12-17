package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.service.ChatService
import org.koin.compose.koinInject

@Composable
internal fun rememberRenameChat(conversation: Conversation): () -> Unit {
    var draft by rememberSaveable(conversation.id.toString()) { mutableStateOf<String?>(null) }
    val value = draft
    if (value != null) {
        val service = koinInject<ChatService>()
        val scope = rememberCoroutineScope()
        var saving by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!saving) draft = null },
            title = { Text(stringResource(R.string.rename_conversation)) },
            text = {
                OutlinedTextField(
                    value = value, singleLine = true, enabled = !saving, isError = failed,
                    onValueChange = { draft = it; failed = false },
                    supportingText = { if (failed) Text(stringResource(R.string.rename_failed)) }
                )
            },
            confirmButton = {
                TextButton(enabled = !saving && value.isNotBlank(), onClick = {
                    saving = true
                    scope.launch {
                        try {
                            service.updateTitle(conversation.id, value.trim())
                            draft = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                }) { Text(stringResource(R.string.chat_page_save)) }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { draft = null }) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
    return { draft = conversation.title }
}
