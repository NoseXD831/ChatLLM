package me.rerere.rikkahub.data.ai.mcp

internal const val GITHUB_RESOURCE = "https://api.githubcopilot.com/mcp/"
internal const val GITHUB_ISSUER = "https://github.com/login/oauth"
internal const val GITHUB_VERIFY = "https://github.com/login/device"

internal fun isGitHubMcp(url: String) = url == GITHUB_RESOURCE || url == GITHUB_RESOURCE.dropLast(1)

internal fun githubClientIdValid(value: String) =
    value.matches(Regex("[A-Za-z0-9]{16,32}"))

internal fun verifiedGitHubEndpoints(metadata: McpOAuthDiscoveryClient.AuthorizationServerMetadata) =
    metadata.issuer == GITHUB_ISSUER &&
        metadata.deviceEndpoint == "https://github.com/login/device/code" &&
        metadata.tokenEndpoint == "https://github.com/login/oauth/access_token"
