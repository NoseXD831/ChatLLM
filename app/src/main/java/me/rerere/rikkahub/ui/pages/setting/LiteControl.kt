package me.rerere.rikkahub.ui.pages.setting

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import me.rerere.ai.provider.*
import me.rerere.rikkahub.R
import okhttp3.OkHttpClient
import okhttp3.Request

private val liteClient by lazy { OkHttpClient.Builder().followSslRedirects(false).build() }

@Composable
internal fun LiteControl(vm: SettingVM) {
    val context = LocalContext.current.applicationContext
    val dir = context.noBackupFilesDir
    val prefs = remember { context.getSharedPreferences("lite-metrics", 0) }
    val scope = rememberCoroutineScope()
    val status by LiteRuntime.status.collectAsState()
    var installed by remember { mutableStateOf(LiteWeights.file(dir).length() == LiteWeights.bytes) }
    var progress by remember { mutableIntStateOf(0) }
    var failure by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val busy = job != null || status.running || status.loading

    fun register(available: Boolean) {
        vm.updateSettings { settings ->
            val old = settings.providers.find { it.id == liteId }
            val others = settings.providers.filterNot { it.id == liteId }
            when {
                available && old == null -> settings.copy(providers=others + ProviderSetting.OpenAI(
                    id=liteId, name="LiteRT-LM", baseUrl="http://127.0.0.1", models=listOf(LiteWeights.model())))
                !available && old != null -> settings.copy(providers=others)
                else -> settings
            }
        }
    }
    LaunchedEffect(Unit) { register(installed) }

    fun work(action: suspend () -> Unit) {
        failure = 0
        job = scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                failure = R.string.lite_incompatible
            } catch (_: Exception) {
                failure = R.string.lite_failed
            } catch (_: LinkageError) {
                failure = R.string.lite_failed
            } finally {
                job = null
            }
        }
    }
    fun install(uri: Uri?) = work {
        progress = 0
        withContext(Dispatchers.IO) {
            val report: (Int) -> Unit = { ensureActive(); progress = it }
            if (uri != null) {
                require(uri.scheme == "content")
                checkNotNull(context.contentResolver.openInputStream(uri)).use {
                    LiteWeights.install(dir, it, report)
                }
            } else {
                liteClient.newCall(Request.Builder().url(LiteWeights.url).build()).execute().use {
                    check(it.isSuccessful)
                    LiteWeights.install(dir, it.body.byteStream(), report)
                }
            }
            prefs.edit().putBoolean("import", uri != null).apply()
        }
        installed = true
        register(true)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null && !busy) install(it)
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(LiteWeights.name, style=MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.lite_info), style=MaterialTheme.typography.bodySmall)
            Text(stringResource(when {
                status.loading -> R.string.lite_loading
                status.running -> R.string.lite_running
                status.ready -> R.string.lite_loaded
                !installed -> R.string.lite_available
                prefs.getBoolean("import", false) -> R.string.lite_imported
                else -> R.string.lite_downloaded
            }))
            if (busy) {
                if (!installed) {
                    LinearProgressIndicator(progress={ progress/100f })
                    TextButton(onClick={ job?.cancel() }) { Text(stringResource(android.R.string.cancel)) }
                } else LinearProgressIndicator()
            } else if (!installed) {
                Button(onClick={ install(null) }) { Text(stringResource(R.string.lite_download)) }
                TextButton(onClick={ picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.lite_import)) }
            } else {
                Button(onClick={ work {
                    if (status.ready) LiteRuntime.unload(context) else LiteRuntime.load(context)
                } }) { Text(stringResource(if (status.ready) R.string.lite_unload else R.string.lite_load)) }
                TextButton(onClick={ deleting=true }) { Text(stringResource(R.string.lite_remove)) }
            }
            if (failure != 0) Text(stringResource(failure), color=MaterialTheme.colorScheme.error)
            status.failure?.let { Text(it, color=MaterialTheme.colorScheme.error) }
            status.loadMs?.let {
                Text(stringResource(when {
                    status.warm -> R.string.lite_warm
                    status.first -> R.string.lite_first
                    else -> R.string.lite_cold
                }))
                Text(stringResource(R.string.lite_stats, it, status.ttftMs ?: "—", status.totalMs ?: "—",
                    status.speed?.let { rate -> "%.2f".format(rate) } ?: "—",
                    status.beforeKiB ?: "—", status.initializedKiB ?: "—", status.endKiB ?: "—"),
                    style=MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (deleting) AlertDialog(
        onDismissRequest={ deleting=false },
        title={ Text(stringResource(R.string.lite_remove)) },
        text={ Text(LiteWeights.name) },
        confirmButton={ TextButton(enabled=!busy, onClick={
            deleting=false
            work {
                LiteRuntime.unload(context, delete=true)
                installed=false
                register(false)
            }
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton={ TextButton(onClick={ deleting=false }) { Text(stringResource(android.R.string.cancel)) } }
    )
}
