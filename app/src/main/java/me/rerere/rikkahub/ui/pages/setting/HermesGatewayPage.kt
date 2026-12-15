package me.rerere.rikkahub.ui.pages.setting

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.hermes.HermesGatewayClient
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class HermesGatewayVM(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("chatllm_gateway", 0)
    internal val client = HermesGatewayClient(viewModelScope)
    var enabled by mutableStateOf(prefs.getBoolean("enabled", false))
        private set
    var address by mutableStateOf(prefs.getString("origin", null) ?: "http://127.0.0.1:9119")

    fun toggle(value: Boolean) {
        if (!value) client.close()
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
    }

    fun connect(token: String, username: String) {
        if (!enabled) return
        val url = address.trim().toHttpUrlOrNull()
        if (url != null && url.username.isBlank() && url.password.isBlank() &&
            url.query == null && url.fragment == null && url.encodedPath == "/"
        ) {
            prefs.edit().putString("origin", url.toString()).apply()
        }
        client.connect(address, token, username)
    }

    override fun onCleared() = client.close()
}

@Composable
private fun IntegrationLayout(title: String, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        LargeFlexibleTopAppBar(title = { Text(title) }, navigationIcon = { BackButton() })
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun IntegrationsPage() {
    val nav = LocalNavController.current
    IntegrationLayout(stringResource(R.string.setting_page_integrations)) {
        CardGroup {
            item(
                onClick = { nav.navigate(Screen.SettingHermesGateway) },
                headlineContent = { Text("Hermes Gateway") },
                supportingContent = { Text("Sesiones y herramientas de un agente externo") },
            )
        }
    }
}

@Composable
internal fun HermesGatewayPage() {
    val vm = viewModel<HermesGatewayVM>(viewModelStoreOwner = LocalActivity.current as ComponentActivity)
    val client = vm.client
    val state by client.state.collectAsStateWithLifecycle()
    var username by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var draft by remember(state.session) { mutableStateOf("") }
    var confirm by remember(state.session, state.online, vm.enabled) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var expanded by remember { mutableStateOf(false) }
    IntegrationLayout("Hermes Gateway") {
        CardGroup {
            switchItem(
                checked = vm.enabled,
                onCheckedChange = { vm.toggle(it); username = ""; token = "" },
                headlineContent = { Text("Activar integración") },
                supportingContent = { Text("Independiente del chat y de los proveedores de ChatLLM") },
            )
        }
        if (!vm.enabled) return@IntegrationLayout
        Text(state.status, style = MaterialTheme.typography.titleMedium)
        if (!state.online && !state.busy) {
            OutlinedTextField(vm.address, { vm.address = it; username = ""; token = "" }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("URL del Gateway") })
            OutlinedTextField(username, { username = it.trim(); token = "" }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Usuario (solo para contraseña)") })
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(),
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                label = { Text(if (username.isBlank()) "Token nativo (opcional)" else "Contraseña") })
            Text("En Termux usa la dirección local del servidor. Para conexiones remotas se requiere HTTPS. Las credenciales no se guardan.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = {
                confirm = "Conectar a " + vm.address + " y consultar las sesiones de este servidor." to {
                    vm.connect(token, username)
                    token = ""
                }
            }) { Text(if (state.status == "Desconectado") "Conectar" else "Reconectar") }
        } else {
            Text(vm.address, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { client.close() }) { Text("Desconectar") }
        }
        if (!state.online) return@IntegrationLayout
        if (state.notice.isNotBlank()) Text(state.notice, color = MaterialTheme.colorScheme.primary)
        val available = !state.busy && !state.streaming
        CardGroup(title = { Text("Sesiones del Gateway") }) {
            item(onClick = { expanded = !expanded },
                headlineContent = { Text("Recientes · " + state.sessions.size) })
            if (expanded && available) {
                state.sessions.forEach { entry ->
                    item(onClick = {
                        confirm = "¿Reanudar esta sesión en Hermes? " + entry.title to {
                            client.open(entry.id)
                            expanded = false
                        }
                    }, headlineContent = { Text(entry.title, maxLines = 2) })
                }
            }
        }
        Row {
            TextButton(onClick = { client.refresh() }, enabled = available) { Text("Actualizar") }
            TextButton(onClick = {
                confirm = "Crear una sesión en el servidor de Hermes." to { client.open() }
            }, enabled = available) { Text("Nueva sesión") }
        }
        if (state.session.isNotEmpty()) {
            Text("Sesión activa", style = MaterialTheme.typography.titleMedium)
            SelectionContainer {
                Column {
                    if (state.history.isNotBlank()) Text(state.history)
                    if (state.answer.isNotBlank()) Text(state.answer)
                }
            }
            if (state.streaming) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(enabled = !state.busy, onClick = {
                    confirm = "¿Interrumpir esta generación en Hermes?" to { client.interrupt() }
                }) { Text("Interrumpir") }
            } else {
                OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(),
                    label = { Text("Mensaje para esta sesión") }, maxLines = 6)
                Button(enabled = available && draft.isNotBlank(), onClick = {
                    val message = draft.trim()
                    confirm = "Enviar este mensaje a Hermes. El agente podrá utilizar las herramientas autorizadas en el servidor.\n\n$message" to {
                        client.submit(message)
                        draft = ""
                    }
                }) { Text("Enviar a Hermes") }
            }
        }
        OutlinedButton(onClick = { client.tools() }, enabled = available) { Text("Consultar herramientas") }
        state.tools.forEach { Text(it) }
    }
    confirm?.let { action ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Hermes Gateway") },
            text = { Text(action.first, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { confirm = null; action.second() }) { Text("Confirmar") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } })
    }
}
