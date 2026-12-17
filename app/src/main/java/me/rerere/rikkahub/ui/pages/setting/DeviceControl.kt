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
internal fun DeviceControl(vm: SettingVM) {
    val context = LocalContext.current
    val dir = context.noBackupFilesDir
    val prefs = context.devicePrefs()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<DeviceWeight?>(null) }
    var remove by remember { mutableStateOf<DeviceWeight?>(null) }
    var backup by remember { mutableStateOf(prefs.getString("fallback",null)) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun sync() {
        val installed = deviceCatalog.filter { it.file(dir).length() == it.bytes }
        vm.updateSettings { settings ->
            val old = settings.providers.find { it.id == deviceId }
            val models = installed.map { w ->
                old?.models?.find { it.modelId == w.name }
                    ?: Model(modelId=w.name,displayName=w.name,contextLength=4096)
            }
            val others = settings.providers.filterNot { it.id == deviceId }
            settings.copy(providers = if (models.isEmpty()) others else others + ProviderSetting.OpenAI(
                id=deviceId, name="Qwen · Local", baseUrl="http://127.0.0.1",models=models))
        }
    }
    fun choose(name: String?) {
        prefs.edit().putString("fallback",name).apply()
        backup = name
    }
    val supported = android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
    TextButton(onClick = { open=true; if (supported) sync() }) {
        Text(stringResource(R.string.device_title))
        if (active != null) Text(" $progress%")
    }
    if (!open) return
    AlertDialog(onDismissRequest = { open=false },
        title = { Text(stringResource(R.string.device_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (supported) R.string.device_help else R.string.device_arm))
                if (supported) deviceCatalog.forEach { w ->
                    HorizontalDivider()
                    Text("${w.name} · Q8 · ${w.bytes/1000000} MB",style=MaterialTheme.typography.titleSmall)
                    when {
                        active == w -> {
                            LinearProgressIndicator(progress = { progress / 100f })
                            TextButton(onClick={ job?.cancel() }) { Text(stringResource(android.R.string.cancel)+" $progress%") }
                        }
                        w.file(dir).length() == w.bytes -> {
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
                                    w.download(dir) { progress=it }
                                    sync()
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error=true }
                                finally { active=null }
                            }
                        }) { Text(stringResource(R.string.local_pull)) }
                    }
                }
                if (error) Text(stringResource(R.string.device_error),color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={ TextButton(onClick={ open=false }) { Text(stringResource(android.R.string.ok)) } })
    remove?.let { w ->
        AlertDialog(onDismissRequest={ remove=null },title={ Text(stringResource(R.string.device_remove)) },
            text={ Text(w.name) },confirmButton={ TextButton(onClick={
                if (w.file(dir).delete()) {
                    if (backup==w.name) choose(null)
                    sync()
                }
                remove=null
            }) { Text(stringResource(R.string.device_delete)) } },
            dismissButton={ TextButton(onClick={ remove=null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
