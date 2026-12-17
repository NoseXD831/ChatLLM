package me.rerere.rikkahub.ui.pages.setting

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.ai.mcp.McpManager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.R

class SettingVM(
    private val settingsStore: SettingsStore,
    private val mcpManager: McpManager
) :
    ViewModel() {
    // 设置在应用启动时就读进了内存，初始值直接取当前值；
    // 用占位值的话，每次进设置页第一帧都是默认设置，随后才跳成真实数据
    val settings: StateFlow<Settings> = settingsStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = settingsStore.settingsFlow.value.takeUnless { it.init }
                ?: Settings(init = true, providers = emptyList()),
        )

    val launchCount: StateFlow<Int> = settingsStore.launchCountFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, 0)

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            settingsStore.update(fn)
        }
    }

    private var localJob: Job? = null
    internal val localStatus = MutableStateFlow(OllamaState())

    fun cancelLocal() = localJob?.cancel()

    fun syncLocal(tag: String? = null) {
        if (localJob?.isCompleted == false) return
        localJob = viewModelScope.launch {
            localStatus.value = OllamaState(busy = true, message = R.string.local_connecting)
            try {
                if (tag != null) LocalOllama.pull(tag) { event ->
                    localStatus.value = OllamaState(true, when {
                        event.status == "success" -> R.string.local_connecting
                        event.status.startsWith("verifying") -> R.string.local_verify
                        else -> R.string.local_downloading
                    }, event.fraction)
                }
                val entries = LocalOllama.installed()
                settingsStore.update { it.copy(providers = it.providers.withLocalModels(entries)) }
                val message = when {
                    tag != null && entries.none { it.modelId == tag || it.modelId == "$tag:latest" } -> R.string.local_not_chat
                    entries.isEmpty() -> R.string.local_empty
                    else -> R.string.local_ready
                }
                localStatus.value = OllamaState(message = message, names = entries.map { it.modelId })
            } catch (cancel: CancellationException) {
                localStatus.value = OllamaState(message = R.string.local_cancelled)
                throw cancel
            } catch (e: Exception) {
                localStatus.value = OllamaState(message = when {
                    e is java.net.ConnectException -> R.string.local_unavailable
                    tag != null -> R.string.local_pull_failed
                    else -> R.string.local_check_failed
                })
            }
        }
    }
}

internal data class OllamaState(
    val busy: Boolean = false,
    val message: Int = 0,
    val fraction: Float? = null,
    val names: List<String> = emptyList()
)
