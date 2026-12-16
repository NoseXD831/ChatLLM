package me.rerere.rikkahub.data.hermes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal class GatewayError(val reason: String) : IOException(reason)

internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

// See docs/CHATLLM.md for the two upstream revisions. Never log a WebSocket URL.
internal class GatewayAuthentication(private val http: OkHttpClient, address: String) {
    private val base = (address.trim().trimEnd('/') + "/").toHttpUrl().also {
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(it.isHttps || it.host in setOf("127.0.0.1", "localhost", "::1"))
    }

    private fun request(path: String) = Request.Builder().url(requireNotNull(base.resolve(path)))

    private fun read(req: Request.Builder): String {
        http.newCall(req.build()).execute().use { response ->
            if (response.code == 401 || response.code == 403) throw GatewayError("Autenticación necesaria o caducada")
            if (!response.isSuccessful) throw GatewayError("HTTP ${response.code}")
            val source = response.body.source()
            if (source.request(2_000_001)) throw GatewayError("Respuesta demasiado grande")
            return source.readUtf8()
        }
    }

    fun nativeTicket(ticket: String): Request {
        require(base.host in setOf("127.0.0.1", "::1") && base.encodedPath == "/")
        require(ticket.matches(Regex("[a-zA-Z0-9._~-]+")))
        return request("api/ws").header("Sec-WebSocket-Protocol",
            "hermes-gateway-v1, hermes-gateway-ticket.$ticket").build()
    }

    fun dial(bearer: String, username: String): Request {
        val status = Json.parseToJsonElement(read(request("api/status"))).jsonObject
        val gated = status.str("auth_required") == "true" || bearer.isNotEmpty() || username.isNotEmpty()
        val secret = if (gated) {
            if (bearer.isBlank()) throw GatewayError("Se requiere autenticación")
            if (username.isNotBlank()) {
                val body = buildJsonObject {
                    put("provider", "basic")
                    put("username", username)
                    put("password", bearer)
                    put("next", "")
                }
                read(request("auth/password-login").post(body.toString().toRequestBody("application/json".toMediaType())))
            }
            val post = request("api/auth/ws-ticket")
                .apply { if (username.isBlank()) header("Authorization", "Bearer $bearer") }
                .post("{}".toRequestBody())
            Json.parseToJsonElement(read(post)).jsonObject.str("ticket")
        } else {
            Regex("""__HERMES_SESSION_TOKEN__\s*=\s*"([^"]+)"""").find(read(request("")))?.groupValues?.get(1).orEmpty()
        }
        if (secret.isBlank()) throw GatewayError("El servidor no ofreció una sesión compatible")
        val url = requireNotNull(base.resolve("api/ws")).newBuilder()
            .addQueryParameter(if (gated) "ticket" else "token", secret).build()
        return Request.Builder().url(url).header("Origin", base.resolve("/")!!.toString().trimEnd('/')).build()
    }
}

internal class GatewayConnection : WebSocketListener(), AutoCloseable {
    private val cookies = mutableMapOf<String, Cookie>()
    private val jar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(this@GatewayConnection) {
                if (!closed) cookies.forEach { this@GatewayConnection.cookies[it.name] = it }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(this@GatewayConnection) {
            cookies.values.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
        }
    }
    private val http = OkHttpClient.Builder().cookieJar(jar).followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val ready = CompletableDeferred<Unit>()
    private val serial = AtomicLong()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    val events = Channel<JsonObject>(512)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false

    suspend fun connect(address: String, bearer: String, username: String = "", native: Boolean = false) {
        val request = withContext(Dispatchers.IO) {
            val auth = GatewayAuthentication(http, address)
            if (native) auth.nativeTicket(bearer.trim()) else auth.dial(bearer, username)
        }
        synchronized(this) {
            check(!closed)
            socket = http.newWebSocket(request, this)
        }
        withTimeout(20000) { ready.await() }
    }

    suspend fun call(method: String, params: JsonObject = buildJsonObject {}): JsonObject {
        val id = serial.incrementAndGet().toString()
        val result = CompletableDeferred<JsonObject>()
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        pending[id] = result
        try {
            if (closed || socket?.send(frame.toString()) != true) throw GatewayError("Sin conexión")
            return withTimeout(30000) { result.await() }
        } finally {
            pending.remove(id)
        }
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (webSocket.request().header("Sec-WebSocket-Protocol") != null &&
            response.header("Sec-WebSocket-Protocol") != "hermes-gateway-v1") {
            fail("Gateway protocol mismatch")
            webSocket.cancel()
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val msg = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        if (msg.str("method") == "event") {
            val event = msg["params"] as? JsonObject ?: return
            if (event.str("type") == "gateway.ready") ready.complete(Unit)
            else if (!events.trySend(event).isSuccess) fail("Flujo interrumpido")
            return
        }
        val reply = pending.remove(msg.str("id")) ?: return
        val result = msg["result"] as? JsonObject
        if (result != null) reply.complete(result)
        else reply.completeExceptionally(GatewayError("Solicitud rechazada · " +
            ((msg["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
        fail(if (response?.code in listOf(401, 403)) "Autenticación caducada" else "Conexión interrumpida")

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = fail("Desconexión · $code")

    @Synchronized private fun fail(reason: String) {
        if (closed) return
        closed = true
        cookies.clear()
        val error = GatewayError(reason)
        ready.completeExceptionally(error)
        pending.values.forEach { it.completeExceptionally(error) }
        events.close(error)
        socket?.close(1000, null)
        socket = null
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }

    override fun close() = fail("Desconectado")
}
