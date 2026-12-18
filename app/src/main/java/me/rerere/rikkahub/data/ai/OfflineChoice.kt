package me.rerere.rikkahub.data.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import me.rerere.ai.provider.*

internal fun Context.devicePrefs() = getSharedPreferences("offline-model", Context.MODE_PRIVATE)

internal fun offlineChoice(context: Context, providers: List<ProviderSetting>, selected: Model): Model {
    val local = providers.firstOrNull { it.enabled && it.id == deviceId }
    if (local != null && local.models.any { it.id == selected.id })
        return automaticText(context, local.models, selected)
    val name = context.devicePrefs().getString("fallback", null) ?: return selected
    if (providers.any { (it.id == deviceId || (it as? ProviderSetting.OpenAI)?.baseUrl == "$OLLAMA_HOST_LOCAL/v1") &&
                it.models.any { model -> model.id == selected.id } }) return selected
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return selected
    if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
        return selected
    val weight = deviceCatalog.find { it.name == name } ?: return selected
    if (!weight.ready(context.noBackupFilesDir)) return selected
    return providers.firstOrNull { it.id == deviceId && it.enabled }?.models
        ?.find { it.modelId == name } ?: selected
}
