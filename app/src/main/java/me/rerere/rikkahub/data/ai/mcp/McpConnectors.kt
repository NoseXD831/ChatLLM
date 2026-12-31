package me.rerere.rikkahub.data.ai.mcp

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only provider-owned endpoints. Never infer an identity from a user-editable display name. */
internal enum class McpConnector(val label: String, val url: String) {
    GITHUB("GitHub", GITHUB_RESOURCE),
    NOTION("Notion", "https://mcp.notion.com/mcp"),
    LINEAR("Linear", "https://mcp.linear.app/mcp");

    fun matches(server: String) = when (this) {
        GITHUB -> isGitHubMcp(server)
        else -> url == server
    }

    fun config() = McpServerConfig.StreamableHTTPServer(
        url = url,
        commonOptions = McpCommonOptions(name = label),
    )

    fun verifyIssuer(issuer: String) {
        val expected = if (this == GITHUB) GITHUB_ISSUER else McpOAuthDiscoveryClient.serverOrigin(url)
        require(issuer == expected) { "OAuth identity" }
    }

    fun verifyBrowserEndpoints(meta: McpOAuthDiscoveryClient.AuthorizationServerMetadata) {
        require(this != GITHUB)
        verifyIssuer(meta.issuer.orEmpty())
        val origin = McpOAuthDiscoveryClient.serverOrigin(url)
        for (endpoint in listOfNotNull(meta.authorizationEndpoint, meta.tokenEndpoint, meta.registrationEndpoint)) {
            require(McpOAuthDiscoveryClient.serverOrigin(endpoint) == origin) { "OAuth identity" }
        }
    }

    companion object {
        fun from(server: String) = entries.firstOrNull { it.matches(server) }
    }
}

internal fun McpServerConfig.canUseOAuth() = commonOptions.enable && commonOptions.name.isNotBlank() &&
    commonOptions.headers.none { it.first.trim().equals("Authorization", true) } &&
    validOAuthEndpoint(serverUrl, serverUrl)

internal fun isSafeAuthorizationUrl(url: String, server: String): Boolean {
    val endpoint = url.toHttpUrlOrNull() ?: return false
    return validOAuthEndpoint(url, server) && endpoint.queryParameterNames.none {
        it in setOf("client_id", "redirect_uri", "response_type", "code_challenge", "code_challenge_method",
            "state", "resource", "scope", "client_secret")
    }
}

internal fun requireValidIssuer(received: String?, expected: String, required: Boolean) {
    require((received == null && !required) || received == expected) { "OAuth identity" }
}
