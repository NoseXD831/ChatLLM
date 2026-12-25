package me.rerere.rikkahub.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.provider.*
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.java.KoinJavaComponent.getKoin

internal fun Settings.withLocalModels(available: List<LiteWeights>): Settings {
    val old = providers.find { it.id == liteId }
    val models = available.map { entry ->
        old?.models?.firstOrNull { it.modelId == entry.id }?.copy(abilities = entry.abilities, inputModalities = entry.inputs)
            ?: entry.model()
    }
    return when {
        models.isEmpty() -> copy(providers = providers.filterNot { it.id == liteId })
        old == null -> copy(providers = providers + ProviderSetting.OpenAI(
            id = liteId, name = "LiteRT-LM", baseUrl = "http://127.0.0.1", models = models))
        else -> copy(providers = providers.map { if (it.id == liteId) it.copyProvider(models = models) else it })
    }
}

internal fun rangeStart(code: Int, range: String?, offset: Long, size: Long): Long {
    if (code == 200) return 0
    require(code == 206 && offset in 0 until size && range == "bytes $offset-${size - 1}/$size")
    return offset
}

class LiteDownload(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val TAG = "litert-download"
        private val client by lazy { OkHttpClient.Builder().followSslRedirects(false).build() }
        private val transfers = Mutex()
        private val active = ConcurrentHashMap<String, okhttp3.Call>()
        // Gated access is deliberately process-only. Never persist credentials in WorkManager.
        private val tokens = ConcurrentHashMap<String, String>()
        fun partial(context: Context, model: LiteWeights) = File(context.noBackupFilesDir, "${model.sha}.part")
        fun start(context: Context, model: LiteWeights, token: String?) {
            val request = OneTimeWorkRequestBuilder<LiteDownload>().addTag(TAG).addTag(model.sha)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("sha" to model.sha)).build()
            if (token != null) tokens[model.sha] = token
            WorkManager.getInstance(context).enqueueUniqueWork(model.sha, ExistingWorkPolicy.KEEP, request)
        }
        fun pause(context: Context, model: LiteWeights) {
            WorkManager.getInstance(context).cancelUniqueWork(model.sha)
            active[model.sha]?.cancel()
            tokens.remove(model.sha)
        }
        suspend fun discard(context: Context, model: LiteWeights) = withContext(Dispatchers.IO) {
            transfers.withLock { partial(context, model).delete() }
        }
    }

    private val ctx get() = applicationContext
    private fun notification(item: LiteWeights, label: Int, percent: Int? = null): android.app.Notification {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(TAG, ctx.getString(R.string.local_downloads),
            NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(ctx, TAG)
            .setSmallIcon(if (percent == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true).setContentTitle(item.label)
            .setContentText(ctx.getString(label) + (percent?.let { " · $it%" } ?: ""))
            .setOngoing(percent != null).apply {
                if (percent != null) {
                    setProgress(100, percent, false)
                    addAction(0, ctx.getString(R.string.local_pause), WorkManager.getInstance(ctx).createCancelPendingIntent(id))
                }
            }.build()
    }

    private suspend fun progress(item: LiteWeights, percent: Int) {
        val n = notification(item, R.string.local_downloads, percent)
        setForeground(if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(8714, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(8714, n))
        setProgress(workDataOf("percent" to percent))
    }

    private fun finished(item: LiteWeights, label: Int) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) runCatching { manager.notify(item.sha, 8715, notification(item, label)) }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val item = LiteWeights.entries.singleOrNull { it.sha == inputData.getString("sha") }
            ?: return@withContext Result.failure()
        transfers.withLock {
            var label = R.string.lite_failed
            try {
                val dir = ctx.noBackupFilesDir
                if (!item.installed(dir)) {
                    val token = tokens.remove(item.sha)
                    if (item.gated && token == null) label = R.string.lite_denied
                    check(!item.gated || token != null)
                    val part = partial(ctx, item)
                    if (part.length() > item.bytes) part.delete()
                    val offset = part.length()
                    check(dir.usableSpace > item.bytes - offset + 64_000_000)
                    var last = (offset * 100 / item.bytes).toInt()
                    progress(item, last)
                    if (offset < item.bytes) {
                        val request = Request.Builder().url(item.url).apply {
                            header("Accept-Encoding", "identity")
                            if (offset > 0) header("Range", "bytes=$offset-")
                            if (item.gated) header("Authorization", "Bearer $token")
                        }.build()
                        check(request.url.isHttps && request.url.host == "huggingface.co")
                        val call = client.newCall(request)
                        active[item.sha] = call
                        call.execute().use { response ->
                            if (response.code in listOf(401, 403)) label = R.string.lite_denied
                            if (response.code == 416) part.delete()
                            if (response.code in 500..599) throw IOException()
                            val start = rangeStart(response.code, response.header("Content-Range"), offset, item.bytes)
                            var count = start
                            val input = response.body.byteStream()
                            val buffer = ByteArray(128 * 1024)
                            java.io.FileOutputStream(part, start > 0).use { out ->
                                while (true) {
                                    ensureActive()
                                    val size = input.read(buffer)
                                    if (size < 0) break
                                    count += size
                                    require(count <= item.bytes)
                                    out.write(buffer, 0, size)
                                    val percent = (count * 100 / item.bytes).toInt()
                                    if (percent != last) {
                                        progress(item, percent)
                                        last = percent
                                    }
                                }
                            }
                        }
                    }
                    if (part.length() != item.bytes) throw IOException()
                    val digest = MessageDigest.getInstance("SHA-256")
                    part.inputStream().use { stream ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            ensureActive()
                            val n = stream.read(buf)
                            if (n < 0) break
                            digest.update(buf, 0, n)
                        }
                    }
                    if (digest.digest().toHexString() != item.sha) {
                        part.delete()
                        error("Invalid model")
                    }
                    ensureActive()
                    check(!item.file(dir).exists() && part.renameTo(item.file(dir)))
                    ctx.getSharedPreferences("lite-metrics", 0).edit()
                        .remove(if (item == LiteWeights.QWEN_SMALL) "import" else "import-${item.sha}").apply()
                }
                val available = LiteWeights.all(dir).filter { it.installed(dir) }
                getKoin().get<SettingsStore>().update { it.withLocalModels(available) }
                finished(item, R.string.lite_installed)
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (e is IOException && runAttemptCount < 3 && !item.gated) Result.retry()
                else {
                    finished(item, label)
                    Result.failure(workDataOf("denied" to (label == R.string.lite_denied)))
                }
            } finally {
                active.remove(item.sha)
            }
        }
    }
}
