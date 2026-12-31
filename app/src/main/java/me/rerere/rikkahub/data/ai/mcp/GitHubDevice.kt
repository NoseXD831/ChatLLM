package me.rerere.rikkahub.data.ai.mcp

import me.rerere.oauth.OAuthHttpClient

internal const val GITHUB_TOKEN_ENDPOINT = "https://github.com/login/oauth/access_token"
internal const val GITHUB_RESOURCE = "https://api.githubcopilot.com/mcp/"
internal const val GITHUB_ISSUER = "https://github.com/login/oauth"
internal const val GITHUB_VERIFY = "https://github.com/login/device"

internal fun isGitHubMcp(url: String) = url == GITHUB_RESOURCE || url == GITHUB_RESOURCE.dropLast(1)

internal fun githubClientIdValid(value: String) =
    value.matches(Regex("[A-Za-z0-9]{16,32}"))

internal fun verifiedGitHubEndpoints(metadata: McpOAuthDiscoveryClient.AuthorizationServerMetadata) =
    metadata.issuer == GITHUB_ISSUER &&
        metadata.deviceEndpoint == "https://github.com/login/device/code" &&
        metadata.tokenEndpoint == GITHUB_TOKEN_ENDPOINT

internal fun githubScopes(value: String) =
    value.split(Regex("[,\\s]+")).filter(String::isNotEmpty).distinct().joinToString(" ")

internal fun githubDeviceGrant(
    clientId: String,
    scope: String,
    token: OAuthHttpClient.TokenResponse,
): McpOAuthState {
    require(githubClientIdValid(clientId))
    require(token.accessToken.isNotBlank() && token.tokenType.equals("bearer", true))
    return McpOAuthState(
        enabled = true,
        clientId = clientId,
        tokenEndpoint = GITHUB_TOKEN_ENDPOINT,
        scope = githubScopes(token.scope ?: scope),
        accessToken = token.accessToken,
        expiresAt = computeExpiry(token.expiresIn),
        refreshToken = token.refreshToken?.takeIf { it.isNotBlank() },
        refreshExpiresAt = computeExpiry(token.refreshTokenExpiresIn),
    )
}

internal suspend fun OAuthHttpClient.refreshGitHubGrant(
    grant: McpOAuthState,
    now: Long = System.currentTimeMillis(),
): McpOAuthState {
    val clientId = grant.clientId?.takeIf(::githubClientIdValid)
    val disconnected = McpOAuthState(enabled = true, clientId = clientId, scope = grant.scope)
    if (clientId == null || grant.tokenEndpoint != GITHUB_TOKEN_ENDPOINT) return disconnected
    if (grant.refreshToken.isNullOrBlank() || grant.refreshExpiresAt in 1..now) {
        // A legacy access token can still be used until its actual expiration.
        return if (grant.expiresAt in 1..now || !grant.isAuthorized) disconnected else grant
    }
    val token = try {
        refreshToken(OAuthHttpClient.RefreshTokenRequest(
            tokenEndpoint = GITHUB_TOKEN_ENDPOINT,
            clientId = clientId,
            refreshToken = grant.refreshToken,
        ))
    } catch (_: OAuthHttpClient.RefreshTokenRejected) {
        return disconnected
    }
    val updated = githubDeviceGrant(clientId, grant.scope.orEmpty(), token)
    return if (updated.refreshToken != null) updated else updated.copy(
        refreshToken = grant.refreshToken, refreshExpiresAt = grant.refreshExpiresAt,
    )
}

internal suspend fun <T> retryGitHubSetup(block: suspend () -> T): T {
    for (attempt in 0..1) {
        try {
            return block()
        } catch (e: java.io.IOException) {
            if (e !is java.net.UnknownHostException && e !is java.net.SocketTimeoutException) throw e
            kotlinx.coroutines.delay(1000L shl attempt)
        }
    }
    return block()
}
