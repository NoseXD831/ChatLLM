package me.rerere.rikkahub.data.ai.mcp

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import me.rerere.rikkahub.R
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.oauth.OAuthAuthorizationLauncher
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

private const val TAG = "McpOAuthCoordinator"
private const val TOKEN_REFRESH_LEEWAY_MS = 60_000L
internal const val MCP_OAUTH_CALLBACK_PORT = 52_134
internal const val MCP_OAUTH_CALLBACK_PATH = "/oauth/callback"
internal const val MCP_OAUTH_REDIRECT_URI =
    "http://localhost:$MCP_OAUTH_CALLBACK_PORT$MCP_OAUTH_CALLBACK_PATH"
private val OAUTH_CALLBACK_TIMEOUT = 5.minutes

/**
 * 负责 MCP OAuth 的授权、令牌刷新与持久化。
 *
 * 连接生命周期由配置流的消费者管理；令牌持久化后，配置变化会自然触发连接替换。
 */
internal class McpOAuthCoordinator(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val oauthClient: OAuthHttpClient,
    private val discoveryClient: McpOAuthDiscoveryClient,
    private val callbackServer: OAuthLoopbackCallbackServer,
    private val authorizationLauncher: OAuthAuthorizationLauncher,
    private val updateStatus: (Uuid, McpStatus) -> Unit,
) {
    private val authorizationJobs = ConcurrentHashMap<Uuid, Job>()
    private val refreshLocks = ConcurrentHashMap<Uuid, Mutex>()

    val userCodes = MutableStateFlow<Map<Uuid, String>>(emptyMap())

    fun startAuthorization(config: McpServerConfig, context: Context, clientId: String = "", scope: String = "") {
        authorizationJobs.remove(config.id)?.cancel()
        userCodes.update { it - config.id }
        val job = appScope.launch {
            updateStatus(config.id, McpStatus.Authorizing)
            try {
                if (isGitHubMcp(config.serverUrl)) authorizeGitHub(config, clientId, scope)
                else authorize(config, context.applicationContext, clientId.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "OAuth authorization failed for ${config.commonOptions.name}")
                currentCoroutineContext().ensureActive()
                val message = when {
                    e is OAuthHttpClient.DeviceAuthorizationException && e.error == "expired_token" -> R.string.device_expired
                    e is OAuthHttpClient.DeviceAuthorizationException && e.error == "access_denied" -> R.string.device_denied
                    e is java.net.UnknownHostException || e is java.net.SocketTimeoutException -> R.string.auth_network
                    e is OAuthHttpClient.DeviceAuthorizationException && e.error == "device_flow_disabled" -> R.string.auth_device_disabled
                    e is OAuthHttpClient.DeviceAuthorizationException && e.error == "incorrect_client_credentials" -> R.string.auth_identifier
                    e.message == "OAuth timeout" -> R.string.auth_timed_out
                    e.message == "S256 PKCE unavailable" -> R.string.auth_pkce
                    e.message == "Invalid client" -> R.string.auth_identifier
                    e.message == "GitHub issuer" -> R.string.auth_identity
                    e.message == "GitHub scope" -> R.string.auth_scope_invalid
                    e.message == "No protected resource metadata" -> R.string.auth_discovery
                    isGitHubMcp(config.serverUrl) -> R.string.github_auth_failed
                    e.message == "Dynamic registration unsupported and no client ID configured" -> R.string.auth_registration
                    e.message == "No authorization server metadata" -> R.string.auth_discovery
                    else -> R.string.auth_generic_failure
                }
                updateStatus(config.id, McpStatus.Error(context.getString(message)))
            }
        }
        authorizationJobs[config.id] = job
        job.invokeOnCompletion {
            if (authorizationJobs.remove(config.id, job)) userCodes.update { it - config.id }
        }
    }

    fun cancelAuthorization(configId: Uuid) {
        authorizationJobs.remove(configId)?.cancel()
        userCodes.update { it - configId }
        updateStatus(configId, McpStatus.NeedsAuthorization)
    }

    fun forget(configId: Uuid) {
        authorizationJobs.remove(configId)?.cancel()
        userCodes.update { it - configId }
        refreshLocks.remove(configId)
    }

    suspend fun clearAuthorization(config: McpServerConfig): McpServerConfig {
        forget(config.id)
        persistOAuthState(config, null)
        return settingsStore.settingsFlow.value.mcpServers.find { it.id == config.id }
            ?: config.clone(commonOptions = config.commonOptions.copy(oauth = null))
    }

    /**
     * 按 serverId 串行刷新。获得锁后重新读取配置，避免并发工具调用重复使用同一个 refresh token。
     */
    suspend fun ensureFreshToken(configInput: McpServerConfig): McpServerConfig {
        val lock = refreshLocks.computeIfAbsent(configInput.id) { Mutex() }
        return lock.withLock {
            val config = settingsStore.settingsFlow.value.mcpServers.find { it.id == configInput.id }
                ?: configInput
            val oauth = config.commonOptions.oauth ?: return@withLock config
            if (!oauth.enabled || oauth.refreshToken.isNullOrBlank()) return@withLock config

            val expired = oauth.expiresAt > 0 &&
                System.currentTimeMillis() >= oauth.expiresAt - TOKEN_REFRESH_LEEWAY_MS
            if (!oauth.accessToken.isNullOrBlank() && !expired) return@withLock config

            val tokenEndpoint = oauth.tokenEndpoint ?: return@withLock config
            require(validOAuthEndpoint(tokenEndpoint, config.serverUrl))
            val clientId = oauth.clientId ?: return@withLock config
            runCatching {
                val token = oauthClient.refreshToken(
                    OAuthHttpClient.RefreshTokenRequest(
                        tokenEndpoint = tokenEndpoint,
                        clientId = clientId,
                        clientSecret = oauth.clientSecret,
                        refreshToken = oauth.refreshToken,
                        resources = listOf(McpOAuthDiscoveryClient.canonicalResource(config.serverUrl)),
                        scope = oauth.scope,
                    )
                )
                val updated = oauth.copy(
                    accessToken = token.accessToken,
                    refreshToken = token.refreshToken ?: oauth.refreshToken,
                    expiresAt = computeExpiry(token.expiresIn),
                    scope = token.scope ?: oauth.scope,
                )
                persistOAuthState(config, updated)
                config.clone(commonOptions = config.commonOptions.copy(oauth = updated))
            }.getOrElse {
                Log.w(TAG, "Token refresh failed for ${config.commonOptions.name}")
                config
            }
        }
    }

    suspend fun needsAuthorization(config: McpServerConfig, error: Throwable): Boolean {
        if (config.commonOptions.headers.any { it.first.equals("Authorization", ignoreCase = true) }) {
            return false
        }
        if (isGitHubMcp(config.serverUrl) && looksUnauthorized(error)) return true
        return runCatching {
            val issuer = runCatching { discoveryClient.discoverProtectedResource(config.serverUrl) }
                .getOrNull()?.authorizationServers?.firstOrNull()
                ?: McpOAuthDiscoveryClient.serverOrigin(config.serverUrl)?.takeIf { looksUnauthorized(error) }
                ?: return false
            require(validOAuthEndpoint(issuer, config.serverUrl))
            val metadata = discoveryClient.discoverAuthorizationServer(issuer)
            require(metadata.authorizationEndpoint != null && metadata.tokenEndpoint != null)
        }
            .onFailure {
                Log.i(TAG, "OAuth probe failed for ${config.commonOptions.name}")
            }
            .isSuccess
    }

    private suspend fun authorizeGitHub(config: McpServerConfig, clientId: String, scope: String) {
        require(githubClientIdValid(clientId))
        require(config.commonOptions.headers.none { it.first.equals("Authorization", true) })
        val resource = discoveryClient.discoverProtectedResource(GITHUB_RESOURCE)
        require(resource.resource?.let(::isGitHubMcp) == true && GITHUB_ISSUER in resource.authorizationServers) { "GitHub issuer" }
        require(scope.isBlank() || scope.split(" ").all { it in resource.scopesSupported.orEmpty() }) { "GitHub scope" }
        val metadata = discoveryClient.discoverAuthorizationServer(GITHUB_ISSUER)
        require(verifiedGitHubEndpoints(metadata)) { "GitHub issuer" }
        val challenge = oauthClient.requestDeviceAuthorization(
            OAuthHttpClient.DeviceAuthorizationRequest(requireNotNull(metadata.deviceEndpoint), clientId, scope)
        )
        require(challenge.verificationUri.trimEnd('/') == GITHUB_VERIFY)
        require(challenge.userCode.matches(Regex("[A-Za-z0-9-]{4,20}")))
        currentCoroutineContext().ensureActive()
        userCodes.update { it + (config.id to challenge.userCode) }
        val token = oauthClient.awaitDeviceToken(
            OAuthHttpClient.DeviceTokenRequest(requireNotNull(metadata.tokenEndpoint), clientId, challenge.deviceCode),
            challenge
        )
        currentCoroutineContext().ensureActive()
        require(token.accessToken.isNotBlank() && token.tokenType.equals("bearer", true))
        persistOAuthState(config, McpOAuthState(
            enabled = true, clientId = clientId, tokenEndpoint = metadata.tokenEndpoint,
            scope = token.scope ?: scope, accessToken = token.accessToken,
            expiresAt = computeExpiry(token.expiresIn)
        ))
    }

    private suspend fun authorize(config: McpServerConfig, context: Context, supplied: String) = withContext(Dispatchers.IO) {
        val serverUrl = config.serverUrl
        require(serverUrl.isNotBlank()) { "Missing server URL" }

        // 部分服务器（如 Zomato）不提供 RFC 9728 元数据，按旧版规范退回到服务器 origin 作为授权服务器
        val protectedResource = runCatching { discoveryClient.discoverProtectedResource(serverUrl) }
            .onFailure { Log.i(TAG, "Protected resource discovery failed, fallback to server origin") }
            .getOrNull()
        val issuer = protectedResource?.authorizationServers?.firstOrNull()
            ?: McpOAuthDiscoveryClient.serverOrigin(serverUrl)
            ?: error("Missing authorization server")
        require(validOAuthEndpoint(issuer, serverUrl))
        val metadata = discoveryClient.discoverAuthorizationServer(issuer)
        require(metadata.codeChallengeMethodsSupported?.contains("S256") != false) { "S256 PKCE unavailable" }
        listOfNotNull(metadata.authorizationEndpoint, metadata.tokenEndpoint, metadata.registrationEndpoint)
            .forEach { require(validOAuthEndpoint(it, serverUrl)) }
        val authorizationEndpoint = metadata.authorizationEndpoint
            ?: error("Missing authorization_endpoint")
        val tokenEndpoint = metadata.tokenEndpoint
            ?: error("Missing token_endpoint")
        val scope = config.commonOptions.oauth?.scope
            ?: protectedResource?.scopesSupported?.joinToString(" ")
            ?: metadata.scopesSupported?.joinToString(" ")

        val pkce = oauthClient.generatePkce()
        val state = oauthClient.generateState()
        val resource = McpOAuthDiscoveryClient.canonicalResource(serverUrl)
        val callbackSession = callbackServer.openSession(context, state)
        try {
            val redirectUri = callbackSession.redirectUri
            check(redirectUri == MCP_OAUTH_REDIRECT_URI) {
                "Unexpected OAuth redirect URI"
            }
            val existing = config.commonOptions.oauth
            val canReuseClient = existing?.redirectUri == redirectUri &&
                existing.tokenEndpoint == tokenEndpoint && existing.authorizationEndpoint == authorizationEndpoint &&
                existing.registrationEndpoint == metadata.registrationEndpoint && !existing.clientId.isNullOrBlank()
            var clientId = existing?.clientId.takeIf { canReuseClient }
            var clientSecret = existing?.clientSecret.takeIf { canReuseClient }
            if (clientId?.startsWith("https://") == true && supplied.isEmpty()) {
                // A URL identity must be explicitly supplied for this client, never inherited.
                clientId = null
                clientSecret = null
            }
            if (supplied.isNotEmpty()) {
                require(validPublicClient(supplied, metadata.clientIdMetadataDocumentSupported)) { "Invalid client" }
                clientId = supplied
                clientSecret = null
            }
            if (clientId.isNullOrBlank()) {
                val registrationEndpoint = metadata.registrationEndpoint
                    ?: error("Dynamic registration unsupported and no client ID configured")
                val registration = oauthClient.registerClient(
                    registrationEndpoint = registrationEndpoint,
                    request = OAuthHttpClient.ClientRegistrationRequest(
                        clientName = config.commonOptions.name.ifBlank { "ChatLLM" },
                        redirectUris = listOf(redirectUri),
                        tokenEndpointAuthMethod = metadata.registrationAuthMethod(),
                        scope = scope,
                    ),
                )
                clientId = registration.clientId
                clientSecret = registration.clientSecret
            }

            persistOAuthState(
                config,
                McpOAuthState(
                    enabled = true,
                    clientId = clientId,
                    clientSecret = clientSecret,
                    authorizationEndpoint = authorizationEndpoint,
                    tokenEndpoint = tokenEndpoint,
                    registrationEndpoint = metadata.registrationEndpoint,
                    redirectUri = redirectUri,
                    scope = scope,
                )
            )

            val authorizationUrl = oauthClient.buildAuthorizationUrl(
                OAuthHttpClient.AuthorizationRequest(
                    authorizationEndpoint = authorizationEndpoint,
                    clientId = clientId,
                    redirectUri = redirectUri,
                    pkce = pkce,
                    state = state,
                    scope = scope,
                    resources = listOf(resource),
                )
            )
            withContext(Dispatchers.Main) {
                authorizationLauncher.launch(context, authorizationUrl)
            }

            val callback = callbackSession.awaitCallback(OAUTH_CALLBACK_TIMEOUT)
                ?: error("OAuth timeout")
            callback.error?.let { error(buildAuthorizationError(it, callback.errorDescription)) }
            val code = callback.code ?: error("Missing authorization code")

            val token = oauthClient.exchangeAuthorizationCode(
                OAuthHttpClient.AuthorizationCodeTokenRequest(
                    tokenEndpoint = tokenEndpoint,
                    clientId = clientId,
                    clientSecret = clientSecret,
                    code = code,
                    codeVerifier = pkce.verifier,
                    redirectUri = redirectUri,
                    resources = listOf(resource),
                )
            )
            persistOAuthState(
                config,
                McpOAuthState(
                    enabled = true,
                    clientId = clientId,
                    clientSecret = clientSecret,
                    authorizationEndpoint = authorizationEndpoint,
                    tokenEndpoint = tokenEndpoint,
                    registrationEndpoint = metadata.registrationEndpoint,
                    redirectUri = redirectUri,
                    scope = token.scope ?: scope,
                    accessToken = token.accessToken,
                    refreshToken = token.refreshToken,
                    expiresAt = computeExpiry(token.expiresIn),
                )
            )
        } finally {
            withContext(NonCancellable) {
                callbackSession.close()
            }
        }
    }

    private fun buildAuthorizationError(error: String, description: String?): String =
        if (description.isNullOrBlank()) "Authorization failed: $error" else "Authorization failed: $error ($description)"

    private suspend fun persistOAuthState(config: McpServerConfig, oauth: McpOAuthState?) {
        settingsStore.update { old ->
            old.copy(
                mcpServers = old.mcpServers.map { server ->
                    if (server.id != config.id || server.serverUrl != config.serverUrl) server
                    else server.clone(commonOptions = server.commonOptions.copy(oauth = oauth))
                }
            )
        }
    }

    private fun computeExpiry(expiresIn: Long?): Long =
        if (expiresIn != null && expiresIn > 0) {
            System.currentTimeMillis() + expiresIn * 1000
        } else {
            0L
        }

    private fun looksUnauthorized(error: Throwable): Boolean {
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return message.contains("401") ||
            message.contains("unauthorized") ||
            message.contains("invalid_token") ||
            message.contains("invalid access token") ||
            message.contains("missing or invalid")
    }
}
