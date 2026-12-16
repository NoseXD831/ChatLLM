package me.rerere.rikkahub.service

import android.content.Context
import androidx.work.*
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.libraryScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import org.koin.java.KoinJavaComponent.getKoin
import kotlin.uuid.Uuid

internal fun taskMarker(context: Context, id: Uuid) = File(context.noBackupFilesDir, "task-$id")

internal suspend fun scheduleTask(context: Context, assistant: Assistant, text: String, minutes: Long) =
    withContext(Dispatchers.IO) {
        require(minutes in 1..525600 && text.isNotBlank() && text.length <= 4000)
        val chat = Uuid.random()
        val work = OneTimeWorkRequestBuilder<AssistantTask>()
            .setInitialDelay(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("assistant" to assistant.id.toString(), "chat" to chat.toString(),
                "scope" to assistant.libraryScope()))
            .addTag(assistant.libraryScope()).addTag("chat/$chat").build()
        val marker = taskMarker(context, chat)
        marker.writeText(text)
        try {
            WorkManager.getInstance(context).enqueue(work).result.get()
        } catch (e: Exception) {
            marker.delete()
            throw e
        }
    }

class AssistantTask(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Never repeat a potentially billable request after process death.
        if (runAttemptCount != 0) return Result.failure()
        val chat = Uuid.parse(inputData.getString("chat") ?: return Result.failure())
        val marker = taskMarker(applicationContext, chat)
        return try {
            val settings = getKoin().get<SettingsStore>().awaitLoaded()
            val assistant = settings.assistants.single { it.id.toString() == inputData.getString("assistant") }
            require(assistant.libraryScope() == inputData.getString("scope"))
            val prompt = withContext(Dispatchers.IO) { marker.readText() }
            getKoin().get<ChatService>().scheduledReply(chat, assistant.id, prompt)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.failure()
        } finally {
            // Keep only the approval marker for the conversation and any later resumption.
            if (marker.exists()) marker.writeText("")
        }
    }
}
