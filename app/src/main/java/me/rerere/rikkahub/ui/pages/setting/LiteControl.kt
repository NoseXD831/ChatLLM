package me.rerere.rikkahub.ui.pages.setting

import android.provider.OpenableColumns
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Download01
import androidx.compose.ui.Alignment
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
    var catalog by remember { mutableStateOf(emptyList<LiteWeights>()) }
    var gpu by remember { mutableStateOf(LiteRuntime.gpuEnabled(context)) }
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var deleting by remember { mutableStateOf<LiteWeights?>(null) }
    var confirm by remember { mutableStateOf<LiteWeights?>(null) }
    var copied by remember { mutableLongStateOf(0L) }
    var importing by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<LiteWeights?>(null) }
    fun importKey(item: LiteWeights) = if (item == LiteWeights.QWEN_SMALL) "import" else "import-${item.sha}"
    var progress by remember { mutableIntStateOf(0) }
    var failure by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }

    val busy = job != null || status.running || status.loading

    suspend fun syncModels() {
        val available = withContext(Dispatchers.IO) { LiteWeights.all(dir).filter { it.installed(dir) } }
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
        job = scope.launch(start = CoroutineStart.LAZY) {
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
                downloading = null
                importing = false
            }
        }
        job?.start()
    }
    fun download(item: LiteWeights) {
        selected = item.sha
        if (item.gated) {
            uriHandler.openUri("${item.page}/blob/${item.revision}/${item.filename}")
        } else confirm = item
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) work {
            importing = true
            copied = 0
            val item = withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                val resolver = context.contentResolver
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
                checkNotNull(resolver.openInputStream(uri)).use { input ->
                    LiteRuntime.importModel(context, requireNotNull(name), input) { copied = it }
                }
            }
            prefs.edit().putBoolean(importKey(item), true).apply()
            selected = item.sha
            syncModels()
        }
    }

    confirm?.let { item ->
        AlertDialog(
            onDismissRequest={ confirm=null },
            title={ Text(item.label) },
            text={ Text("Hugging Face · litert-community · ${item.bytes / 1048576} MiB") },
            confirmButton={ TextButton(enabled=!busy, onClick={
                confirm=null
                work {
                    downloading = item
                    progress = 0
                    withContext(Dispatchers.IO) {
                        liteClient.newCall(Request.Builder().url(item.url).build()).execute().use { response ->
                            check(response.isSuccessful)
                            item.install(dir, response.body.byteStream()) { ensureActive(); progress = it }
                        }
                        prefs.edit().putBoolean(importKey(item), false).apply()
                    }
                    syncModels()
                }
            }) { Text(stringResource(R.string.lite_download)) } },
            dismissButton={ TextButton(onClick={ confirm=null }) { Text(stringResource(android.R.string.cancel)) } }
        )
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
    OutlinedButton(enabled=!busy, onClick={ picker.launch(arrayOf("*/*")) }) {
        Text(stringResource(R.string.lite_import))
    }
    Text(stringResource(R.string.lite_trusted), style=MaterialTheme.typography.bodySmall)
    if (importing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(if (copied < 0) stringResource(R.string.lite_validating) else "${copied / 1048576} MiB")
        TextButton(onClick={ job?.cancel() }) { Text(stringResource(android.R.string.cancel)) }
    }
    if (failure != 0) Text(stringResource(failure), color=MaterialTheme.colorScheme.error)
    val shown = (catalog.filter { it.custom } + LiteWeights.entries).filter { item ->
        query.split(' ').all { "${item.label} LiteRT-LM".contains(it, ignoreCase=true) } || downloading == item
    }
    if (shown.isEmpty()) Text(stringResource(R.string.lite_no_match))
    shown.forEach { weight ->
        val installed = weight in catalog
        val active = status.weight == weight
        val ready = active && status.ready
        val expanded = selected == weight.sha
        OutlinedCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={ selected=if (expanded) null else weight.sha }, modifier=Modifier.weight(1f)) {
                    Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
                        Text(weight.label, style=MaterialTheme.typography.titleMedium)
                        Text("${weight.bytes / 1048576} MiB · " + stringResource(when (weight.thinking) {
                            LiteThinking.ALWAYS -> R.string.lite_always
                            LiteThinking.OPTIONAL -> R.string.lite_optional
                            LiteThinking.NONE -> R.string.lite_text
                        }), style=MaterialTheme.typography.bodySmall)
                        if (!expanded && installed) Text(stringResource(R.string.lite_installed))
                    }
                    Icon(if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                        contentDescription=stringResource(if (expanded) R.string.lite_collapse else R.string.lite_expand))
                }
                if (!installed) IconButton(enabled=!busy, onClick={ download(weight) }) {
                    Icon(HugeIcons.Download01, contentDescription=stringResource(R.string.lite_download))
                }
            }
            if (downloading == weight) {
                LinearProgressIndicator(progress={ progress/100f }, modifier=Modifier.fillMaxWidth())
                TextButton(onClick={ job?.cancel() }) { Text("$progress% · " + stringResource(android.R.string.cancel)) }
            }
            if (expanded) Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.lite_info), style=MaterialTheme.typography.bodySmall)
                if (weight.heavy) Text(stringResource(R.string.lite_heavy), color=MaterialTheme.colorScheme.error)
                Text(stringResource(when {
                    active && status.loading -> R.string.lite_loading
                    active && status.running -> R.string.lite_running
                    ready -> R.string.lite_loaded
                    !installed -> R.string.lite_available
                    weight.custom || prefs.getBoolean(importKey(weight), false) -> R.string.lite_imported
                    else -> R.string.lite_downloaded
                }))
                if (busy) {
                    if (active && (status.loading || status.running)) LinearProgressIndicator()
                } else if (!installed) {
                    if (weight.gated) Text(stringResource(R.string.lite_license))
                    Button(onClick={ download(weight) }) { Text(stringResource(R.string.lite_download)) }
                    TextButton(onClick={ picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.lite_import)) }
                } else {
                    Button(onClick={ work {
                        if (ready) LiteRuntime.unload(context, weight) else LiteRuntime.load(context, weight)
                    } }) { Text(stringResource(if (ready) R.string.lite_unload else R.string.lite_load)) }
                    TextButton(onClick={ deleting=weight }) { Text(stringResource(R.string.lite_remove)) }
                }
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
    deleting?.let { weight -> AlertDialog(
        onDismissRequest={ deleting=null },
        title={ Text(stringResource(R.string.lite_remove)) },
        text={ Text(weight.label) },
        confirmButton={ TextButton(enabled=!busy, onClick={
            deleting=null
            work {
                LiteRuntime.unload(context, weight, delete=true)
                syncModels()
            }
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton={ TextButton(onClick={ deleting=null }) { Text(stringResource(android.R.string.cancel)) } }
    )
    }
}
