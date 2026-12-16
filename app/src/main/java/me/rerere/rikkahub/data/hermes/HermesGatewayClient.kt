package me.rerere.rikkahub.data.hermes

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

internal data class RemoteSession(val id: String, val title: String)
internal data class GatewayState(
    val online: Boolean = false,
    val busy: Boolean = false,
    val status: String = "Desconectado",
    val sessions: List<RemoteSession> = emptyList(),
    val session: String = "",
    val history: String = "",
    val answer: String = "",
    val streaming: Boolean = false,
    val tools: List<String> = emptyList(),
    val notice: String = "",
)

private fun JsonObject.rows(name: String) = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun Throwable.safeMessage() = when (this) {
    is GatewayError -> reason
    is TimeoutCancellationException -> "Tiempo de espera agotado"
    is IllegalArgumentException -> "URL o formato incompatible"
    else -> "No se pudo conectar. Comprueba la dirección y el servidor."
}

// Owned by the Activity, never by ChatService. No request is replayed on reconnect.
internal class HermesGatewayClient(private val scope: CoroutineScope) : AutoCloseable {
    private val current = MutableStateFlow(GatewayState())
    val state = current.asStateFlow()
    private var transport: GatewayConnection? = null
    private var connectionJob: Job? = null

    fun connect(address: String, bearer: String, username: String = "", native: Boolean = false) {
        close()
        val client = GatewayConnection()
        transport = client
        current.value = GatewayState(busy = true, status = "Conectando…")
        connectionJob = scope.launch {
            try {
                client.connect(address, bearer, username, native)
                val rows = client.listSessions()
                if (transport !== client) return@launch
                current.value = GatewayState(online = true, status = "Conectado · JSON-RPC", sessions = rows)
                for (event in client.events) {
                    if (transport === client) current.update { handleGatewayEvent(it, event) }
                }
            } catch (e: Exception) {
                if (transport === client) current.value = GatewayState(status = e.safeMessage())
            } finally {
                client.close()
                if (transport === client) transport = null
            }
        }
    }

    private suspend fun GatewayConnection.listSessions() = call("session.list", buildJsonObject {
        put("limit", 30)
    }).also { require(it["sessions"] is JsonArray) }.rows("sessions").mapNotNull {
        val id = it.str("id")
        if (id.isBlank()) null else RemoteSession(id, it.str("title").ifBlank { it.str("preview").take(80) }.ifBlank { id })
    }

    private fun request(action: suspend GatewayConnection.() -> Unit) {
        val client = transport ?: return
        if (!current.value.online || current.value.busy) return
        current.update { it.copy(busy = true, notice = "") }
        scope.launch {
            try {
                client.action()
            } catch (e: Exception) {
                if (client === transport) current.update { it.copy(notice = e.safeMessage(), streaming = false) }
            } finally {
                if (client === transport) current.update { it.copy(busy = false) }
            }
        }
    }

    fun refresh() = request {
        val rows = listSessions()
        if (transport === this) current.update { it.copy(sessions = rows) }
    }

    fun tools() = request {
        val groups = call("tools.list").rows("toolsets").map {
            it.str("name") + " · " + it.str("tool_count") + if (it.str("enabled") == "true") " ✓" else ""
        }
        if (transport === this) current.update { it.copy(tools = groups, notice = "Grupos de herramientas: " + groups.size) }
    }

    fun open(id: String? = null) = request {
        val result = if (id == null) call("session.create") else call("session.resume", buildJsonObject {
            put("session_id", id)
        })
        val session = result.str("session_id")
        require(session.isNotBlank())
        val transcript = result.rows("messages").takeLast(30)
            .filter { it.str("role") in setOf("user", "assistant") }
            .joinToString("\n\n") { it.str("role") + " · " + it.str("text").ifEmpty { it.str("content") } }
        if (transport === this) current.update {
            it.copy(session = session, history = transcript.takeLast(32000), answer = "",
                streaming = result.str("running") == "true")
        }
    }

    fun submit(text: String) = request {
        val before = current.value
        if (before.session.isBlank() || text.isBlank() || before.streaming) return@request
        current.update {
            it.copy(history = (it.history + "\n" + it.answer + "\n\nTú · " + text).trim().takeLast(32000),
                answer = "", streaming = true)
        }
        call("prompt.submit", buildJsonObject {
            put("session_id", before.session)
            put("text", text)
        })
    }

    fun interrupt() = request {
        call("session.interrupt", buildJsonObject { put("session_id", current.value.session) })
        if (transport === this) current.update { it.copy(streaming = false, notice = "Interrupción solicitada") }
    }

    override fun close() {
        val old = transport
        transport = null
        connectionJob?.cancel()
        old?.close()
        current.value = GatewayState()
    }
}

internal fun handleGatewayEvent(state: GatewayState, event: JsonObject): GatewayState {
    val payload = event["payload"] as? JsonObject ?: buildJsonObject {}
    val session = event.str("session_id").ifEmpty { payload.str("session_id") }
    if (state.session.isBlank() || session != state.session) return state
    val text = payload.str("text")
    return when (event.str("type")) {
        "message.start" -> state.copy(streaming = true)
        "message.delta", "message.token" -> state.copy(answer = (state.answer + text).takeLast(64000), streaming = true)
        "message.complete" -> state.copy(answer = text.ifEmpty { state.answer }.takeLast(64000), streaming = false)
        "message.done" -> state.copy(streaming = false)
        "tool.start" -> state.copy(notice = "Herramienta · " + payload.str("name").take(80))
        "approval.request" -> state.copy(notice = "Aprobación pendiente en Hermes. No se autorizó automáticamente.")
        "error" -> state.copy(streaming = false, notice = "Hermes notificó un error de sesión")
        else -> state
    }
}
