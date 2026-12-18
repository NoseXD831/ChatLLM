package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import me.rerere.ai.provider.*
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.devicePrefs
import okhttp3.OkHttpClient
import okhttp3.Request

private val downloads = OkHttpClient.Builder().followSslRedirects(false).build()

private fun DeviceWeight.readyFile(dir: File) = file(dir).length() == bytes

private suspend fun DeviceWeight.download(dir: File, report: (Int) -> Unit) = withContext(Dispatchers.IO) {
    check(dir.usableSpace > bytes + 64000000)
    val tmp = File.createTempFile("weight-", ".part", dir)
    val call = downloads.newCall(Request.Builder().url(url).build())
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var last = -1
        call.execute().use { response ->
            check(response.isSuccessful)
            val input = response.body.byteStream()
            tmp.outputStream().use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    count += n
                    check(count <= bytes)
                    digest.update(buffer,0,n)
                    output.write(buffer,0,n)
                    val percent = (100 * count / bytes).toInt()
                    if (percent != last) { report(percent); last = percent }
                }
            }
        }
        check(count == bytes && digest.digest().joinToString("") { "%02x".format(it) } == hash)
        ensureActive()
        check(tmp.renameTo(file(dir)))
    } finally {
        watcher.cancel()
        tmp.delete()
    }
}

@Composable
internal fun DeviceControl(vm: SettingVM, visible: Boolean, query: String, bottom: androidx.compose.ui.unit.Dp,
    ollama: @Composable () -> Unit) {
    val context = LocalContext.current
    val dir = context.noBackupFilesDir
    val prefs = context.devicePrefs()
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(prefs.getString("mode","AUTO")) }
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var active by remember { mutableStateOf<DeviceWeight?>(null) }
    var remove by remember { mutableStateOf<DeviceWeight?>(null) }
    var backup by remember { mutableStateOf(prefs.getString("fallback",null)) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun sync() {
        val installed = deviceCatalog.filter { it.ready(dir) }
        vm.updateSettings { settings ->
            val old = settings.providers.find { it.id == deviceId }
            val models = installed.map { w ->
                old?.models?.find { it.modelId == w.name }
                    ?: w.model()
            }
            val others = settings.providers.filterNot { it.id == deviceId }
            settings.copy(providers = if (models.isEmpty()) others else others + ProviderSetting.OpenAI(
                id=deviceId, name="Local", baseUrl="http://127.0.0.1",models=models))
        }
    }
    fun choose(name: String?) {
        prefs.edit().putString("fallback",name).apply()
        backup = name
    }
    val supported = android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
    if (!visible) return
    LaunchedEffect(supported) { if (supported) sync() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp)
        .padding(bottom=bottom + 20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                val groups = deviceCatalog.filter { it.quant == "Q4_K_M" || it.ready(dir) }.groupBy { it.family }
                groups.forEach { (family, entries) ->
                    val shown = entries.filter { family.contains(query,true) || it.name.contains(query,true) }
                    if (!supported || shown.isEmpty()) return@forEach
                    val visual = entries.first().projector != null
                    val opened = expanded==family || query.isNotBlank() || active?.family==family
                    Surface(onClick={ expanded=if (opened) "" else family },
                        shape=MaterialTheme.shapes.large, color=MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("$family · Local",style=MaterialTheme.typography.titleMedium)
                                Text(stringResource(if (visual) R.string.visual_model else R.string.text_model),
                                    style=MaterialTheme.typography.bodySmall)
                            }
                            Text(if (opened) "−" else "+",style=MaterialTheme.typography.titleLarge)
                        }
                    }
                    if (opened) shown.forEach { w ->
                    Text("${if (w.quant=="Q8_0") w.name+" Q8" else w.name} · ${w.owner}${w.projector?.owner?.takeIf { it != w.owner }?.let { " + $it" }.orEmpty()} · ${w.total/1000000} MB",style=MaterialTheme.typography.titleSmall)
                    when {
                        active == w -> {
                            LinearProgressIndicator(progress = { progress / 100f })
                            TextButton(onClick={ job?.cancel() }) { Text(stringResource(android.R.string.cancel)+" $progress%") }
                        }
                        w.ready(dir) -> {
                            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked=backup==w.name,onCheckedChange={ choose(if (it) w.name else null) })
                                Text(stringResource(R.string.device_auto))
                            }
                            TextButton(onClick={ remove=w },enabled=active==null) { Text(stringResource(R.string.device_delete)) }
                        }
                        else -> Button(enabled=active==null,onClick={
                            active=w; progress=0; error=false
                            job=scope.launch {
                                try {
                                    val files = listOfNotNull(w,w.projector)
                                    check(dir.usableSpace > files.filterNot { it.readyFile(dir) }.sumOf { it.bytes } + 64000000)
                                    var done = 0L
                                    for (part in files) {
                                        if (!part.readyFile(dir)) part.download(dir) { percent ->
                                            progress=((done*100 + part.bytes*percent)/w.total).toInt()
                                        }
                                        done += part.bytes
                                    }
                                    sync()
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error=true }
                                finally { active=null }
                            }
                        }) { Text(stringResource(R.string.local_pull)) }
                    }
                }
                }
                if (error) Text(stringResource(R.string.device_error),color=MaterialTheme.colorScheme.error)
                if ("Ollama".contains(query,true)) ollama()
                HorizontalDivider()
                Text(stringResource(if (supported) R.string.device_help else R.string.device_arm))
                if (supported) {
                    val labels = listOf(stringResource(R.string.acc_auto),"CPU","GPU · Vulkan",stringResource(R.string.acc_mix))
                    Text(stringResource(R.string.acc_title), style=MaterialTheme.typography.titleMedium)
                    Acceleration.entries.chunked(2).forEach { pair ->
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            pair.forEach { option ->
                                FilterChip(selected=mode==option.name,onClick={
                                    mode=option.name
                                    prefs.edit().putString("mode",option.name).apply()
                                },label={ Text(labels[option.ordinal]) })
                            }
                        }
                    }
                    Text(stringResource(R.string.acc_info),style=MaterialTheme.typography.bodySmall)
                    prefs.getString("lastRun",null)?.let {
                        Text(stringResource(R.string.acc_last,it),style=MaterialTheme.typography.labelMedium)
                    }
                }
    }
    remove?.let { w ->
        AlertDialog(onDismissRequest={ remove=null },title={ Text(stringResource(R.string.device_remove)) },
            text={ Text(w.name) },confirmButton={ TextButton(onClick={
                if (w.file(dir).delete()) {
                    w.projector?.file(dir)?.delete()
                    if (backup==w.name) choose(null)
                    sync()
                }
                remove=null
            }) { Text(stringResource(R.string.device_delete)) } },
            dismissButton={ TextButton(onClick={ remove=null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
