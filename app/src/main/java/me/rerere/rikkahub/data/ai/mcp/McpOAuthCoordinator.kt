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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.oauth.OAuthAuthorizationLauncher
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

private const val TAG = "McpOAuthCoordinator"
private const val TOKEN_REFRESH_LEEWAY_MS = 60_000L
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
    private val reconnect: suspend (McpServerConfig) -> Unit,
    private val updateStatus: (Uuid, McpStatus) -> Unit,
) {
    private val authorizationJobs = ConcurrentHashMap<Uuid, Job>()
    private val refreshLocks = ConcurrentHashMap<Uuid, Mutex>()

    val userCodes = MutableStateFlow<Map<Uuid, String>>(emptyMap())

    fun startAuthorization(config: McpServerConfig, context: Context, clientId: String = "", scope: String = "") {
        if (!config.canUseOAuth()) return
        authorizationJobs.remove(config.id)?.cancel()
        userCodes.update { it - config.id }
        val job = appScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            updateStatus(config.id, McpStatus.Authorizing)
            try {
                if (isGitHubMcp(config.serverUrl)) authorizeGitHub(config, clientId, githubScopes(scope))
                else {
                    val auth = McpBrowserOAuth(oauthClient, discoveryClient).authorize(
                        config, clientId.trim(),
                        openSession = { callbackServer.openSession(context.applicationContext, it) },
                        launch = { url ->
                            withContext(Dispatchers.Main) {
                                authorizationLauncher.launch(context.applicationContext, url)
                            }
                        }
                    )
                    persistOAuthState(config, auth)
                }
                currentCoroutineContext().ensureActive()
                val latest = settingsStore.settingsFlow.value.mcpServers.firstOrNull { it.id == config.id }
                if (latest != null && latest.canUseOAuth() && latest.connectionKey() == config.connectionKey()) {
                    // Re-authorizing can yield the same token. Settings may therefore emit no change.
                    reconnect(latest)
                }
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
                    e.message == "OAuth identity" -> R.string.mcp_bad_issuer
                    e.message == "OAuth denied" -> R.string.mcp_oauth_denied
                    e is android.content.ActivityNotFoundException -> R.string.mcp_no_browser
                    e.message == "OAuth registration" -> R.string.mcp_registration_failed
                    e.message == "OAuth exchange" -> R.string.mcp_token_failed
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
        job.start()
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
    suspend fun ensureFreshToken(configInput: McpServerConfig): McpServerConfig? {
        val lock = refreshLocks.computeIfAbsent(configInput.id) { Mutex() }
        return lock.withLock {
            val config = settingsStore.settingsFlow.value.mcpServers.find { it.id == configInput.id }
                ?: configInput
            val oauth = config.commonOptions.oauth ?: return@withLock config
            if (!oauth.enabled || !config.canUseOAuth()) return@withLock config

            val expired = oauth.expiresAt > 0 &&
                System.currentTimeMillis() >= oauth.expiresAt - TOKEN_REFRESH_LEEWAY_MS
            if (!oauth.accessToken.isNullOrBlank() && !expired) return@withLock config

            if (isGitHubMcp(config.serverUrl)) {
                val updated = try {
                    oauthClient.refreshGitHubGrant(oauth)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "GitHub token refresh unavailable")
                    if (oauth.isAuthorized && oauth.expiresAt !in 1..System.currentTimeMillis()) return@withLock config
                    updateStatus(config.id, McpStatus.Error("GitHub OAuth temporarily unavailable"))
                    return@withLock null
                }
                if (updated == oauth) return@withLock config
                persistOAuthState(config, updated)
                return@withLock settingsStore.settingsFlow.value.mcpServers.find { it.id == config.id }
                    ?: config.clone(commonOptions = config.commonOptions.copy(oauth = null))
            }
            if (oauth.refreshToken.isNullOrBlank()) return@withLock config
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
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Token refresh failed for ${config.commonOptions.name}")
                config
            }
        }
    }

    suspend fun needsAuthorization(config: McpServerConfig, error: Throwable): Boolean {
        if (config.commonOptions.headers.any { it.first.equals("Authorization", ignoreCase = true) }) {
            return false
        }
        if (looksUnauthorized(error)) return true
        if (config.commonOptions.oauth?.isAuthorized == true) return false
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
        val challenge = retryGitHubSetup {
            val resource = discoveryClient.discoverProtectedResource(GITHUB_RESOURCE)
            require(resource.resource?.let(::isGitHubMcp) == true && GITHUB_ISSUER in resource.authorizationServers) { "GitHub issuer" }
            require(scope.isBlank() || scope.split(" ").all { it in resource.scopesSupported.orEmpty() }) { "GitHub scope" }
            val metadata = discoveryClient.discoverAuthorizationServer(GITHUB_ISSUER)
            require(verifiedGitHubEndpoints(metadata)) { "GitHub issuer" }
            oauthClient.requestDeviceAuthorization(
                OAuthHttpClient.DeviceAuthorizationRequest(requireNotNull(metadata.deviceEndpoint), clientId, scope)
            )
        }
        require(challenge.verificationUri.trimEnd('/') == GITHUB_VERIFY)
        require(challenge.userCode.matches(Regex("[A-Za-z0-9-]{4,20}")))
        currentCoroutineContext().ensureActive()
        userCodes.update { it + (config.id to challenge.userCode) }
        val token = oauthClient.awaitDeviceToken(
            OAuthHttpClient.DeviceTokenRequest(GITHUB_TOKEN_ENDPOINT, clientId, challenge.deviceCode),
            challenge
        )
        currentCoroutineContext().ensureActive()
        persistOAuthState(config, githubDeviceGrant(clientId, scope, token))
    }

    private suspend fun persistOAuthState(config: McpServerConfig, oauth: McpOAuthState?) {
        currentCoroutineContext().ensureActive()
        settingsStore.update { old ->
            old.copy(
                mcpServers = old.mcpServers.map { server ->
                    if (server.id != config.id || server.serverUrl != config.serverUrl ||
                        (oauth != null && (!server.canUseOAuth() || server.commonOptions.oauth != config.commonOptions.oauth))
                    ) server
                    else server.clone(commonOptions = server.commonOptions.copy(oauth = oauth))
                }
            )
        }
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
