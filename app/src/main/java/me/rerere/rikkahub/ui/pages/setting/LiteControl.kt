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
internal fun LiteControl(vm: SettingVM, query: String) {
    val context = LocalContext.current.applicationContext
    val dir = context.noBackupFilesDir
    val prefs = remember { context.getSharedPreferences("lite-metrics", 0) }
    val scope = rememberCoroutineScope()
    val status by LiteRuntime.status.collectAsState()
    var catalog by remember { mutableStateOf(LiteWeights.entries.filter { it.installed(dir) }) }
    var gpu by remember { mutableStateOf(LiteRuntime.gpuEnabled(context)) }
    var selected by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(status.weight ?: catalog.firstOrNull() ?: LiteWeights.QWEN_SMALL)
    }
    val weight = selected
    val installed = weight in catalog
    val active = status.weight == weight
    val ready = active && status.ready
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val importKey = if (weight == LiteWeights.QWEN_SMALL) "import" else "import-${weight.sha}"
    var progress by remember { mutableIntStateOf(0) }
    var failure by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val busy = job != null || status.running || status.loading

    fun syncModels() {
        val available = LiteWeights.entries.filter { it.installed(dir) }
        catalog = available
        vm.updateSettings { settings ->
            val old = settings.providers.find { it.id == liteId }
            val models = available.map { entry ->
                old?.models?.firstOrNull { it.modelId == entry.id }?.copy(abilities=entry.abilities)
                    ?: entry.model()
            }
            val providers = settings.providers
            when {
                models.isEmpty() -> settings.copy(providers=providers.filterNot { it.id == liteId })
                old == null -> settings.copy(providers=providers + ProviderSetting.OpenAI(
                    id=liteId, name="LiteRT-LM", baseUrl="http://127.0.0.1", models=models))
                else -> settings.copy(providers=providers.map { if (it.id == liteId) it.copyProvider(models=models) else it })
            }
        }
    }
    LaunchedEffect(Unit) { syncModels() }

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
                    weight.install(dir, it, report)
                }
            } else {
                liteClient.newCall(Request.Builder().url(weight.url).build()).execute().use {
                    check(it.isSuccessful)
                    weight.install(dir, it.body.byteStream(), report)
                }
            }
            prefs.edit().putBoolean(importKey, uri != null).apply()
        }
        syncModels()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null && !busy) install(it)
    }
    Text("LiteRT-LM", style=MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(false, true).forEach { useGpu ->
            FilterChip(selected=gpu == useGpu, enabled=!busy, onClick={
                if (gpu != useGpu) work {
                    LiteRuntime.selectGpu(context, useGpu)
                    gpu = useGpu
                }
            }, label={ Text(if (useGpu) "GPU" else "CPU") })
        }
    }
    Text(stringResource(R.string.lite_backend), style=MaterialTheme.typography.bodySmall)
    if (status.ready) Text("${status.weight?.label} · ${if (status.gpu) "GPU" else "CPU"} · " +
        stringResource(R.string.lite_loaded))
    Spacer(Modifier.height(12.dp))
    val shown = LiteWeights.entries.filter { entry ->
        query.split(' ').all { entry.id.contains(it, ignoreCase=true) } || (busy && entry == weight)
    }
    if (shown.isEmpty()) Text(stringResource(R.string.lite_no_match))
    shown.forEach { item ->
        val expanded = item == weight
        OutlinedCard(Modifier.fillMaxWidth()) {
            TextButton(enabled=!busy, onClick={ selected=item; failure=0 }, modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(horizontal=8.dp)) {
                    Text(item.label, style=MaterialTheme.typography.titleMedium)
                    Text("${item.bytes / 1048576} MiB · " + stringResource(when (item.thinking) {
                        LiteThinking.ALWAYS -> R.string.lite_always
                        LiteThinking.OPTIONAL -> R.string.lite_optional
                        LiteThinking.NONE -> R.string.lite_text
                    }), style=MaterialTheme.typography.bodySmall)
                    if (!expanded && item in catalog) Text(stringResource(R.string.lite_installed))
                }
            }
            if (expanded) Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.lite_info), style=MaterialTheme.typography.bodySmall)
                if (weight.heavy) Text(stringResource(R.string.lite_heavy), color=MaterialTheme.colorScheme.error)
                Text(stringResource(when {
                    active && status.loading -> R.string.lite_loading
                    active && status.running -> R.string.lite_running
                    ready -> R.string.lite_loaded
                    !installed -> R.string.lite_available
                    prefs.getBoolean(importKey, false) -> R.string.lite_imported
                    else -> R.string.lite_downloaded
                }))
                if (busy) {
                    if (!installed) {
                        LinearProgressIndicator(progress={ progress/100f })
                        TextButton(onClick={ job?.cancel() }) { Text(stringResource(android.R.string.cancel)) }
                    } else LinearProgressIndicator()
                } else if (!installed) {
                    if (weight.gated) {
                        Text(stringResource(R.string.lite_license))
                        TextButton(onClick={ uriHandler.openUri("${weight.page}/blob/${weight.revision}/${weight.filename}") }) {
                            Text("Hugging Face")
                        }
                    } else Button(onClick={ install(null) }) { Text(stringResource(R.string.lite_download)) }
                    TextButton(onClick={ picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.lite_import)) }
                } else {
                    Button(onClick={ work {
                        if (ready) LiteRuntime.unload(context, weight) else LiteRuntime.load(context, weight)
                    } }) { Text(stringResource(if (ready) R.string.lite_unload else R.string.lite_load)) }
                    TextButton(onClick={ deleting=true }) { Text(stringResource(R.string.lite_remove)) }
                }
                if (failure != 0) Text(stringResource(failure), color=MaterialTheme.colorScheme.error)
                if (active) status.failure?.let { Text(it, color=MaterialTheme.colorScheme.error) }
                if (active) status.loadMs?.let {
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
        Spacer(Modifier.height(8.dp))
    }
    if (deleting) AlertDialog(
        onDismissRequest={ deleting=false },
        title={ Text(stringResource(R.string.lite_remove)) },
        text={ Text(weight.id) },
        confirmButton={ TextButton(enabled=!busy, onClick={
            deleting=false
            work {
                LiteRuntime.unload(context, weight, delete=true)
                syncModels()
            }
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton={ TextButton(onClick={ deleting=false }) { Text(stringResource(android.R.string.cancel)) } }
    )
}
