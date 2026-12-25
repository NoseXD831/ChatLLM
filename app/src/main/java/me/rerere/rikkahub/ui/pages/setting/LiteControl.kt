package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.input.PasswordVisualTransformation
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.components.ui.TagType
import me.rerere.rikkahub.ui.theme.CustomColors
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
import androidx.work.WorkManager
import androidx.work.WorkInfo
import me.rerere.rikkahub.service.LiteDownload
import me.rerere.rikkahub.service.withLocalModels

@Composable
internal fun LiteControl(vm: SettingVM, query: String) {
    val context = LocalContext.current.applicationContext
    val dir = context.noBackupFilesDir
    val prefs = remember { context.getSharedPreferences("lite-metrics", 0) }
    val scope = rememberCoroutineScope()
    val status by LiteRuntime.status.collectAsState()
    var catalog by remember { mutableStateOf(emptyList<LiteWeights>()) }
    var gpu by remember(status) { mutableStateOf(LiteRuntime.gpuEnabled(context)) }
    var automatic by remember(status) { mutableStateOf(prefs.getBoolean("auto", false)) }
    var minutes by remember { mutableIntStateOf(LiteRuntime.minutes(context)) }
    var cap by remember { mutableIntStateOf(LiteRuntime.cap(context)) }
    var metrics by remember { mutableStateOf<Pair<Long, String>?>(null) }
    LaunchedEffect(context) {
        while (isActive) {
            val info = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
            val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val temp = battery?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            metrics = info.availMem / 1048576 to (temp?.takeIf { it != Int.MIN_VALUE }?.let { "${it / 10f} °C" } ?: "—")
            delay(5000)
        }
    }
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val downloads by remember { WorkManager.getInstance(context).getWorkInfosByTagFlow(LiteDownload.TAG) }
        .collectAsState(emptyList())
    val activeTransfer = downloads.firstOrNull { !it.state.isFinished }
    var partial by remember { mutableStateOf(emptyMap<String, Long>()) }
    var deleting by remember { mutableStateOf<LiteWeights?>(null) }
    var restricted by remember { mutableStateOf<LiteWeights?>(null) }
    var copied by remember { mutableLongStateOf(0L) }
    var importing by remember { mutableStateOf(false) }
    val downloading = LiteWeights.entries.firstOrNull { activeTransfer?.tags?.contains(it.sha) == true }
    fun importKey(item: LiteWeights) = if (item == LiteWeights.QWEN_SMALL) "import" else "import-${item.sha}"

    var failure by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }

    val busy = activeTransfer != null || job != null || status.running || status.loading

    suspend fun syncModels() {
        val available = withContext(Dispatchers.IO) { LiteWeights.all(dir).filter { it.installed(dir) } }
        catalog = available
        partial = withContext(Dispatchers.IO) { LiteWeights.entries.associate { it.sha to LiteDownload.partial(context, it).length() } }
        vm.updateSettings { it.withLocalModels(available) }
    }
    LaunchedEffect(downloads.map { it.id to it.state }) { syncModels() }

    fun work(action: suspend () -> Unit) {
        failure = 0
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                failure = R.string.lite_incompatible
            } catch (e: Exception) {
                ensureActive()
                val detail = LiteRuntime.status.value.failure
                if (detail == null || e.message != detail) failure = R.string.lite_failed
            } catch (_: LinkageError) {
                failure = R.string.lite_failed
            } finally {
                job = null
                importing = false
            }
        }
        job?.start()
    }
    fun download(item: LiteWeights, token: String? = null) {
        if (busy) return
        if (item.gated && token == null) {
            restricted = item
            return
        }
        LiteDownload.start(context, item, token)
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

    restricted?.let { item ->
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { restricted = null },
            title = { Text(item.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.lite_license))
                    OutlinedTextField(
                        value = token, onValueChange = { token = it.trim() },
                        label = { Text(stringResource(R.string.lite_token)) },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && token.startsWith("hf_") && token.length > 3, onClick = {
                    download(item, token)
                    token = ""
                    restricted = null
                }) { Text(stringResource(R.string.lite_download)) }
            },
            dismissButton = {
                TextButton(onClick = { restricted = null }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
    Text("LiteRT-LM", style=MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(false, true).forEach { useGpu ->
            FilterChip(selected=!automatic && gpu == useGpu, enabled=!busy, onClick={
                if (automatic || gpu != useGpu) work {
                    LiteRuntime.selectGpu(context, useGpu)
                    automatic = false
                    gpu = useGpu
                }
            }, label={ Text(if (useGpu) "GPU" else "CPU") })
        }
    }
    if (automatic) Text(stringResource(R.string.local_auto))
    if (status.recovered) Text(stringResource(R.string.local_recover))
    metrics?.let { Text(stringResource(R.string.local_metrics, it.first, it.second), style=MaterialTheme.typography.bodySmall) }
    Text(stringResource(R.string.local_idle))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(1, 2, 5, 10).forEach { value ->
            FilterChip(selected=minutes == value, enabled=!busy, onClick={ work {
                LiteRuntime.setMinutes(context, value)
                minutes = value
            } }, label={ Text("$value min") })
        }
    }
    Text(stringResource(R.string.local_cap))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(0, 128, 384, 768).forEach { value ->
            FilterChip(selected=cap == value, enabled=!busy, onClick={
                LiteRuntime.setCap(context, value)
                cap = value
            }, label={ Text(if (value == 0) stringResource(R.string.local_auto) else value.toString()) })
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
    Text(stringResource(R.string.local_downloads), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.local_background), style = MaterialTheme.typography.bodySmall)
    val shown = (catalog.filter { it.custom } + LiteWeights.entries.map { entry ->
        catalog.firstOrNull { it.sha == entry.sha } ?: entry
    }).filter { item ->
        query.split(' ').all { "${item.label} LiteRT-LM".contains(it, ignoreCase=true) } || downloading == item
    }
    if (shown.isEmpty()) Text(stringResource(R.string.lite_no_match))
    shown.sortedByDescending { it == downloading || (partial[it.sha] ?: 0) > 0 }.forEach { weight ->
        val installed = weight in catalog
        val active = status.weight == weight
        val ready = active && status.ready
        val expanded = selected == weight.sha
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = CustomColors.listItemColors.containerColor)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                Row(
                    modifier = Modifier.weight(1f).clickable { selected = if (expanded) null else weight.sha }
                        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AutoAIIcon(name = weight.label, modifier = Modifier.size(40.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(weight.label, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Tag(type = TagType.INFO) { Text("${weight.bytes / 1048576} MiB") }
                            if (installed) Tag(type = TagType.SUCCESS) {
                                Text(stringResource(if (ready) R.string.lite_loaded else R.string.lite_installed))
                            } else if (weight.gated) Tag(type = TagType.WARNING) {
                                Text(stringResource(R.string.lite_restricted))
                            }
                        }
                    }
                    Icon(if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                        contentDescription=stringResource(if (expanded) R.string.lite_collapse else R.string.lite_expand))
                }
                if (!installed) IconButton(enabled=!busy, onClick={ download(weight) }) {
                    Icon(HugeIcons.Download01, contentDescription=stringResource(R.string.lite_download))
                }
            }
            val bytes = partial[weight.sha] ?: 0L
            val failureInfo = downloads.firstOrNull { weight.sha in it.tags && it.state == WorkInfo.State.FAILED }
            if (downloading == weight && activeTransfer != null) {
                val percent = activeTransfer.progress.getInt("percent", (100 * bytes / weight.bytes).toInt())
                LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        activeTransfer.state != WorkInfo.State.RUNNING -> stringResource(R.string.local_wait)
                        percent == 100 -> stringResource(R.string.local_verify)
                        else -> "$percent%"
                    }, Modifier.weight(1f))
                    TextButton(onClick = { LiteDownload.pause(context, weight) }) { Text(stringResource(R.string.local_pause)) }
                }
            } else if (!installed) {
                if (failureInfo != null) Text(
                    stringResource(if (failureInfo.outputData.getBoolean("denied", false)) R.string.lite_denied else R.string.lite_failed),
                    Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.error)
                if (bytes > 0) FlowRow(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(enabled = !busy, onClick = { download(weight) }) {
                        Text("${100 * bytes / weight.bytes}% · " + stringResource(R.string.local_resume))
                    }
                    TextButton(enabled = !busy, onClick = { work {
                        LiteDownload.discard(context, weight)
                        syncModels()
                    } }) { Text(stringResource(R.string.local_discard)) }
                }
            }
            if (expanded) Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if (weight.vision) Text(stringResource(R.string.lite_vision))
                if (!weight.vision || weight.thinking != LiteThinking.NONE) Text(stringResource(when (weight.thinking) {
                    LiteThinking.ALWAYS -> R.string.lite_always
                    LiteThinking.OPTIONAL -> R.string.lite_optional
                    LiteThinking.NONE -> R.string.lite_text
                }))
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
                } else {
                    Button(onClick={ work {
                        if (ready) LiteRuntime.unload(context, weight) else LiteRuntime.load(context, weight)
                    } }) { Text(stringResource(if (ready) R.string.lite_unload else R.string.lite_load)) }
                    OutlinedButton(onClick={ work { LiteRuntime.calibrate(context, weight) } }) {
                        Text(stringResource(R.string.local_bench))
                    }
                    Text(stringResource(R.string.local_bench_note), style=MaterialTheme.typography.bodySmall)
                    if (prefs.contains("cpu-${weight.sha}")) {
                        val cpuMs = prefs.getLong("cpu-${weight.sha}", 0)
                        val gpuMs = prefs.getLong("gpu-${weight.sha}", -1)
                        Text("CPU $cpuMs ms · " + if (gpuMs < 0) stringResource(R.string.local_bench_unavailable) else "GPU $gpuMs ms")
                    }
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
