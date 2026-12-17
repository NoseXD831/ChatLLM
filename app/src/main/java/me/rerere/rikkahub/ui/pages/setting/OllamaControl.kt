package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.localTag

@Composable
internal fun OllamaControl(vm: SettingVM) {
    var open by rememberSaveable { mutableStateOf(false) }
    var model by rememberSaveable { mutableStateOf("smollm2:135m") }
    val status by vm.localStatus.collectAsStateWithLifecycle()
    TextButton(onClick = { open = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text(stringResource(R.string.local_models))
        if (status.busy) {
            Spacer(Modifier.width(8.dp))
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
    }
    if (!open) return
    val tag = model.trim()
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.local_models)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.local_help), style = MaterialTheme.typography.bodyMedium)
                Text("127.0.0.1:11434", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = model, onValueChange = { model = it }, enabled = !status.busy,
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.local_tag)) },
                    isError = tag.isNotEmpty() && !localTag(tag)
                )
                if (!status.busy) {
                    OutlinedButton(onClick = { vm.syncLocal() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.local_sync))
                    }
                } else {
                    val progress = status.fraction
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.local_layer, (progress * 100).toInt()))
                    } else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (status.message != 0) Text(stringResource(status.message))
                status.names.forEach { Text(it, style = MaterialTheme.typography.labelLarge) }
            }
        },
        confirmButton = {
            if (status.busy) TextButton(onClick = { vm.cancelLocal() }) {
                Text(stringResource(R.string.chat_page_cancel))
            } else Button(onClick = { vm.syncLocal(tag) }, enabled = localTag(tag)) {
                Text(stringResource(R.string.local_pull))
            }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.ok)) }
        }
    )
}
