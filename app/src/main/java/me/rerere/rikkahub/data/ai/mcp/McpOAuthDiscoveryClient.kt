package me.rerere.rikkahub.data.ai.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException



/** MCP 授权规范特有的资源服务器与授权服务器元数据发现。 */
internal class McpOAuthDiscoveryClient(
    private val httpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Serializable
    data class ProtectedResourceMetadata(
        val resource: String? = null,
        @SerialName("authorization_servers") val authorizationServers: List<String> = emptyList(),
        @SerialName("scopes_supported") val scopesSupported: List<String>? = null,
        @kotlinx.serialization.Transient val requestedScopes: List<String>? = null,
    )

    @Serializable
    data class AuthorizationServerMetadata(
        val issuer: String? = null,
        @SerialName("device_authorization_endpoint") val deviceEndpoint: String? = null,
        @SerialName("authorization_endpoint") val authorizationEndpoint: String? = null,
        @SerialName("token_endpoint") val tokenEndpoint: String? = null,
        @SerialName("token_endpoint_auth_methods_supported") val authMethods: List<String>? = null,
        @SerialName("registration_endpoint") val registrationEndpoint: String? = null,
        @SerialName("scopes_supported") val scopesSupported: List<String>? = null,
        @SerialName("code_challenge_methods_supported") val codeChallengeMethodsSupported: List<String>? = null,
        @SerialName("authorization_response_iss_parameter_supported") val expectsIssuer: Boolean = false,
        @SerialName("client_id_metadata_document_supported") val clientIdMetadataDocumentSupported: Boolean = false,
    )

    /**
     * 优先根据 MCP Server 401 响应中的 resource_metadata 定位，退回 RFC 9728
     * well-known 路径。
     */
    suspend fun discoverProtectedResource(serverUrl: String): ProtectedResourceMetadata =
        withContext(Dispatchers.IO) {
            val challenge = probeChallenge(serverUrl)
            val candidates = buildList {
                challenge?.metadataUrl?.let { add(it) }
                addAll(wellKnownProtectedResourceUrls(serverUrl))
            }.distinct()
            for (url in candidates) {
                currentCoroutineContext().ensureActive()
                if (!validOAuthEndpoint(url, serverUrl)) continue
                val metadata = runCatching { getJson<ProtectedResourceMetadata>(url) }.getOrNull()
                if (metadata != null && metadata.authorizationServers.isNotEmpty()) {
                    val target = metadata.resource?.let { canonicalResource(it) }
                    if (target != canonicalResource(serverUrl)) continue
                    return@withContext metadata.copy(requestedScopes = challenge?.scopes)
                }
            }
            error("No protected resource metadata")
        }

    /** 依次尝试 RFC 8414 与 OIDC Discovery 的 well-known 路径。 */
    suspend fun discoverAuthorizationServer(issuer: String): AuthorizationServerMetadata =
        withContext(Dispatchers.IO) {
            for (url in wellKnownAuthorizationServerUrls(issuer)) {
                currentCoroutineContext().ensureActive()
                val metadata = runCatching { getJson<AuthorizationServerMetadata>(url) }.getOrNull()
                if (metadata?.authorizationEndpoint != null && metadata.tokenEndpoint != null) {
                    if (metadata.issuer != issuer) continue
                    return@withContext metadata
                }
            }
            error("No authorization server metadata")
        }

    private data class McpChallenge(val metadataUrl: String?, val scopes: List<String>?)

    private suspend fun probeChallenge(serverUrl: String): McpChallenge? {
        if (!validOAuthEndpoint(serverUrl, serverUrl)) return null
        val request = Request.Builder()
            .url(serverUrl)
            .header("Accept", "application/json, text/event-stream")
            .get()
            .build()
        return runCatching {
            executeRaw(request).use { response ->
                if (response.code != 401) return null
                response.challenges().firstOrNull { it.scheme.equals("Bearer", true) }?.let {
                    McpChallenge(
                        it.authParams["resource_metadata"],
                        it.authParams["scope"]?.split(' ')?.filter(String::isNotBlank)?.ifEmpty { null }
                    )
                }
            }
        }.getOrNull()
    }

    private fun wellKnownProtectedResourceUrls(serverUrl: String): List<String> {
        val url = serverUrl.toHttpUrlOrNull() ?: return emptyList()
        val origin = "${url.scheme}://${url.host}${portSuffix(url)}"
        val path = url.encodedPath.trimEnd('/')
        return buildList {
            if (path.isNotEmpty() && path != "/") {
                add("$origin/.well-known/oauth-protected-resource$path")
            }
            add("$origin/.well-known/oauth-protected-resource")
        }.distinct()
    }

    private fun wellKnownAuthorizationServerUrls(issuer: String): List<String> {
        val url = issuer.toHttpUrlOrNull() ?: return emptyList()
        val origin = "${url.scheme}://${url.host}${portSuffix(url)}"
        val path = url.encodedPath.trimEnd('/')
        return buildList {
            if (path.isNotEmpty() && path != "/") {
                add("$origin/.well-known/oauth-authorization-server$path")
                add("$origin/.well-known/openid-configuration$path")
                add("$origin$path/.well-known/openid-configuration")
            }
            add("$origin/.well-known/oauth-authorization-server")
            add("$origin/.well-known/openid-configuration")
        }.distinct()
    }

    private fun portSuffix(url: HttpUrl): String {
        val defaultPort = HttpUrl.defaultPort(url.scheme)
        return if (url.port == defaultPort) "" else ":${url.port}"
    }

    private suspend inline fun <reified T> getJson(url: String): T {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        val text = execute(request)
        return json.decodeFromString(text)
    }

    private suspend fun execute(request: Request): String {
        executeRaw(request).use { response ->
            require(!response.body.source().request(1_048_577)) { "Metadata too large" }
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw IOException("OAuth discovery HTTP ${response.code}")
            }
            return body
        }
    }

    private suspend fun executeRaw(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newBuilder().followRedirects(false)
                .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build().newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) continuation.resume(response) else response.close()
                }
            })
        }

    companion object {
        /** 服务器 origin，用于未提供受保护资源元数据时作为授权服务器 issuer。 */
        fun serverOrigin(serverUrl: String): String? {
            val url = serverUrl.toHttpUrlOrNull() ?: return null
            val defaultPort = HttpUrl.defaultPort(url.scheme)
            val port = if (url.port == defaultPort) "" else ":${url.port}"
            return "${url.scheme}://${url.host}$port"
        }

        /** RFC 8707 与 MCP 规范使用的 canonical resource URI。 */
        fun canonicalResource(serverUrl: String): String {
            if (isGitHubMcp(serverUrl)) return GITHUB_RESOURCE.dropLast(1)
            val url = serverUrl.toHttpUrlOrNull() ?: return serverUrl
            val canonical = url.newBuilder().fragment(null).build().toString()
            // 根路径不带尾部斜杠（如 https://mcp.mongodb.com），与资源服务器声明的 resource 保持一致
            return if (url.encodedPath == "/" && url.query == null) canonical.removeSuffix("/") else canonical
        }
    }
}

internal fun validOAuthEndpoint(endpoint: String, server: String): Boolean {
    val parsed = endpoint.toHttpUrlOrNull() ?: return false
    val origin = server.toHttpUrlOrNull() ?: return false
    if (parsed.username.isNotBlank() || parsed.password.isNotBlank() || parsed.fragment != null) return false
    if (parsed.host in setOf("127.0.0.1", "::1", "localhost")) return parsed.host == origin.host
    return parsed.isHttps
}

internal fun McpOAuthDiscoveryClient.AuthorizationServerMetadata.registrationAuthMethod(): String =
    when {
        authMethods == null || "none" in authMethods -> "none"
        "client_secret_post" in authMethods -> "client_secret_post"
        else -> error("Unsupported token endpoint authentication")
    }

internal fun validPublicClient(id: String, documents: Boolean): Boolean {
    if (id.isBlank() || id.length > 512 || id.any { it.isWhitespace() || it.isISOControl() }) return false
    if (!id.contains("://")) return id.matches(Regex("[a-zA-Z0-9._:-]+"))
    val url = id.toHttpUrlOrNull() ?: return false
    return documents && url.isHttps && url.encodedPath != "/" && url.username.isEmpty() &&
        url.password.isEmpty() && url.query == null && url.fragment == null
}
