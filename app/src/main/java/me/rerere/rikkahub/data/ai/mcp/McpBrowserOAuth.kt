package me.rerere.rikkahub.data.ai.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackSession
import kotlin.time.Duration.Companion.minutes

internal const val MCP_OAUTH_CALLBACK_PORT = 52_134
internal const val MCP_OAUTH_CALLBACK_PATH = "/oauth/callback"
internal const val MCP_OAUTH_REDIRECT_URI =
    "http://localhost:$MCP_OAUTH_CALLBACK_PORT$MCP_OAUTH_CALLBACK_PATH"
private val OAUTH_CALLBACK_TIMEOUT = 5.minutes

internal fun computeExpiry(expiresIn: Long?): Long =
    if (expiresIn != null && expiresIn > 0) {
        System.currentTimeMillis() + expiresIn * 1000
    } else {
        0L
    }

internal class McpBrowserOAuth(
    private val oauthClient: OAuthHttpClient,
    private val discoveryClient: McpOAuthDiscoveryClient,
) {
    suspend fun authorize(
        config: McpServerConfig,
        supplied: String,
        openSession: suspend (String) -> OAuthLoopbackCallbackSession,
        launch: suspend (String) -> Unit,
    ): McpOAuthState = withContext(Dispatchers.IO) {
        val serverUrl = config.serverUrl
        val connector = McpConnector.from(serverUrl)
        require(config.canUseOAuth())

        // 部分服务器（如 Zomato）不提供 RFC 9728 元数据，按旧版规范退回到服务器 origin 作为授权服务器
        val protectedResource = runCatching { discoveryClient.discoverProtectedResource(serverUrl) }
            .onFailure {
                currentCoroutineContext().ensureActive()
                if (connector != null) throw it
            }
            .getOrNull()
        val issuer = protectedResource?.authorizationServers?.firstOrNull()
            ?: McpOAuthDiscoveryClient.serverOrigin(serverUrl)
            ?: error("Missing authorization server")
        require(validOAuthEndpoint(issuer, serverUrl))
        connector?.verifyIssuer(issuer)
        val metadata = discoveryClient.discoverAuthorizationServer(issuer)
        connector?.verifyBrowserEndpoints(metadata)
        require(metadata.codeChallengeMethodsSupported?.contains("S256") == true) { "S256 PKCE unavailable" }
        listOfNotNull(metadata.authorizationEndpoint, metadata.tokenEndpoint, metadata.registrationEndpoint)
            .forEach { require(validOAuthEndpoint(it, serverUrl)) }
        val authorizationEndpoint = metadata.authorizationEndpoint
            ?: error("Missing authorization_endpoint")
        val tokenEndpoint = metadata.tokenEndpoint
            ?: error("Missing token_endpoint")
        require(isSafeAuthorizationUrl(authorizationEndpoint, serverUrl)) { "OAuth identity" }
        val scope = (protectedResource?.requestedScopes ?: protectedResource?.scopesSupported)
            ?.joinToString(" ")?.ifBlank { null }

        val pkce = oauthClient.generatePkce()
        val state = oauthClient.generateState()
        val resource = McpOAuthDiscoveryClient.canonicalResource(serverUrl)
        val callbackSession = openSession(state)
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
            if (clientId?.startsWith("https://") == true &&
                !validPublicClient(clientId, metadata.clientIdMetadataDocumentSupported)) {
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
                val registration = oauthStep("OAuth registration") {
                    oauthClient.registerClient(
                        registrationEndpoint = registrationEndpoint,
                        request = OAuthHttpClient.ClientRegistrationRequest(
                            clientName = "ChatLLM",
                            redirectUris = listOf(redirectUri),
                            tokenEndpointAuthMethod = metadata.registrationAuthMethod(),
                            scope = scope,
                        ),
                    )
                }
                require(registration.clientId.isNotBlank()) { "OAuth registration" }
                clientId = registration.clientId
                clientSecret = registration.clientSecret
            }

            // Commit credentials only after a successful exchange. A cancelled login must
            // never replace a working token or trigger a second unauthenticated connection.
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
            currentCoroutineContext().ensureActive()
            launch(authorizationUrl)

            val callback = callbackSession.awaitCallback(OAUTH_CALLBACK_TIMEOUT)
                ?: error("OAuth timeout")
            requireValidIssuer(callback.issuer, issuer, metadata.expectsIssuer)
            if (callback.error == "access_denied") error("OAuth denied")
            if (callback.error != null) error("OAuth refused")
            val code = callback.code ?: error("Missing authorization code")

            val token = oauthStep("OAuth exchange") {
                oauthClient.exchangeAuthorizationCode(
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
            }
            require(token.accessToken.isNotBlank() && token.tokenType.equals("bearer", true)) { "OAuth exchange" }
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
        } finally {
            withContext(NonCancellable) {
                callbackSession.close()
            }
        }
    }

    private suspend fun <T> oauthStep(stage: String, action: suspend () -> T): T = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: java.net.UnknownHostException) {
        throw e
    } catch (e: java.net.SocketTimeoutException) {
        throw e
    } catch (_: Exception) {
        error(stage)
    }
}
