package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.ProjectLibrary
import me.rerere.rikkahub.data.ai.libraryScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.service.scheduleTask
import me.rerere.rikkahub.service.taskMarker
import kotlin.uuid.Uuid

@Composable
internal fun ProjectControls(assistant: Assistant) = key(assistant.libraryScope()) {
    val context = LocalContext.current.applicationContext
    val scope = assistant.libraryScope()
    val coroutine = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(emptyList<Pair<String, Int>>()) }
    var query by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("60") }
    var confirm by remember { mutableStateOf<String?>(null) }
    fun update(action: (ProjectLibrary) -> Unit = {}) {
        coroutine.launch {
            busy = true
            error = false
            try {
                files = withContext(Dispatchers.IO) {
                    ProjectLibrary(context).use { db -> action(db); db.list(scope) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) update { it.import(scope, uri) }
    }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.project_controls))
    }
    if (open) {
        LaunchedEffect(scope) { update() }
        val manager = remember { WorkManager.getInstance(context) }
        val work by remember(scope) { manager.getWorkInfosByTagFlow(scope) }.collectAsState(emptyList())
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.library_help))
            if (busy) LinearProgressIndicator()
            if (error) Text(stringResource(R.string.project_error), color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !busy, onClick = { picker.launch(arrayOf("text/*", "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream")) }) {
                Text(stringResource(R.string.import_document))
            }
            if (files.isNotEmpty()) OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.find_file)) })
            files.filter { it.first.contains(query, true) }.forEach { (file, count) ->
                Row {
                    Text(stringResource(R.string.indexed_file, file, count), Modifier.weight(1f))
                    TextButton(onClick = { confirm = file }, enabled = !busy) { Text(stringResource(R.string.remove_doc)) }
                }
            }
            Text(stringResource(R.string.scheduled_help))
            OutlinedTextField(prompt, { prompt = it.take(4000) }, label = { Text(stringResource(R.string.task_prompt)) })
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(6) },
                label = { Text(stringResource(R.string.delay_minutes)) })
            Button(enabled = !busy && prompt.isNotBlank() && (minutes.toLongOrNull() ?: 0) in 1L..525600L,
                onClick = { confirm = "" }) { Text(stringResource(R.string.task_schedule)) }
            work.forEach { job ->
                val chat = job.tags.firstOrNull { it.startsWith("chat/") }?.removePrefix("chat/") ?: return@forEach
                Row {
                    val status = when (job.state) {
                        WorkInfo.State.RUNNING -> R.string.activity_running
                        WorkInfo.State.SUCCEEDED -> R.string.activity_done
                        WorkInfo.State.FAILED -> R.string.task_failed
                        WorkInfo.State.CANCELLED -> R.string.task_cancelled
                        else -> R.string.activity_waiting
                    }
                    Text(chat.take(8) + " · " + stringResource(status), Modifier.weight(1f))
                    if (!job.state.isFinished) TextButton(onClick = {
                        manager.cancelWorkById(job.id)
                        taskMarker(context, Uuid.parse(chat)).writeText("")
                    }) { Text(stringResource(R.string.task_cancel)) }
                }
            }
        }
    }
    confirm?.let { file ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(stringResource(if (file.isEmpty()) R.string.task_schedule else R.string.remove_doc)) },
            text = { Text(file.ifEmpty { prompt }) },
            confirmButton = { TextButton(onClick = {
                confirm = null
                if (file.isNotEmpty()) update { it.remove(scope, file) } else coroutine.launch {
                    busy = true
                    try {
                        scheduleTask(context, assistant, prompt, minutes.toLong())
                        prompt = ""
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = true }
                    finally { busy = false }
                }
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
