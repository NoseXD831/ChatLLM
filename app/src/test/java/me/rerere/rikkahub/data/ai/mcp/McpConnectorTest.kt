package me.rerere.rikkahub.data.ai.mcp

import java.net.Proxy
import kotlinx.coroutines.runBlocking
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class McpConnectorTest {
    private val clientId = "TestClient1234567890"

    private fun gitHubClient(code: Int, body: String) = OAuthHttpClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://github.com/login/oauth/access_token", request.url.toString())
            assertEquals("POST", request.method)
            assertNull(request.header("Authorization"))
            val form = request.body as FormBody
            assertEquals(3, form.size)
            assertEquals(mapOf("grant_type" to "refresh_token", "refresh_token" to "original", "client_id" to clientId),
                (0 until form.size).associate { form.name(it) to form.value(it) })
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
    )

    private fun grant() = githubDeviceGrant(clientId, "",
        OAuthHttpClient.TokenResponse("first", expiresIn = 3600, scope = "repo, read:user,repo",
            refreshToken = "original", refreshTokenExpiresIn = 6000))

    @Test fun githubRotatesAndPreservesScopeWithoutSendingSecrets() = runBlocking {
        val first = grant()
        assertEquals("repo read:user", first.scope)
        assertTrue(first.refreshExpiresAt > first.expiresAt)
        val client = gitHubClient(200, """{"access_token":"next","expires_in":28800,
            "refresh_token":"rotated","refresh_token_expires_in":15811200,"token_type":"bearer"}""")
        val next = client.refreshGitHubGrant(first.copy(clientSecret = "unused"))
        assertEquals("next", next.accessToken)
        assertEquals("rotated", next.refreshToken)
        assertTrue(next.refreshExpiresAt > first.refreshExpiresAt)
        assertEquals(first.scope, next.scope)
        assertNull(next.clientSecret)
    }

    @Test fun githubRejectsUntrustedEndpointAndExpiredGrantsBeforeSending() = runBlocking {
        val client = OAuthHttpClient(OkHttpClient.Builder().addInterceptor { throw AssertionError("Unexpected network") }.build())
        val first = grant()
        val legacy = first.copy(refreshToken = null)
        assertEquals(legacy, client.refreshGitHubGrant(legacy, first.expiresAt - 1))
        for (invalid in listOf(first.copy(tokenEndpoint = "https://example.org/token"),
            first.copy(clientId = ""), first.copy(refreshExpiresAt = 1), legacy)) {
            val state = client.refreshGitHubGrant(invalid, first.expiresAt)
            assertFalse(state.isAuthorized)
            assertNull(state.refreshToken)
        }
    }

    @Test fun githubSeparatesRevocationFromTemporaryFailures() = runBlocking {
        for ((status, error) in listOf(200 to "bad_refresh_token", 400 to "invalid_grant")) {
            val state = gitHubClient(status, """{"error":"$error"}""").refreshGitHubGrant(grant())
            assertFalse(state.isAuthorized)
            assertNull(state.refreshToken)
            assertEquals(clientId, state.clientId)
        }
        val result = runCatching { gitHubClient(503, """{"error":"invalid_grant"}""").refreshGitHubGrant(grant()) }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertFalse(result.exceptionOrNull() is OAuthHttpClient.RefreshTokenRejected)
    }

    @Test fun githubSetupRetriesNetworkErrorsOnly() = runBlocking {
        var attempts = 0
        val value = retryGitHubSetup {
            if (++attempts == 1) throw java.net.UnknownHostException()
            "ready"
        }
        assertEquals("ready", value)
        assertEquals(2, attempts)
        val invalid = runCatching { retryGitHubSetup { attempts++; error("issuer") } }
        assertTrue(invalid.isFailure)
        assertEquals(3, attempts)
    }

    @Test fun exactProviderAndManualAuthorization() {
        for (connector in McpConnector.entries) {
            val config = connector.config()
            assertEquals(connector, McpConnector.from(config.url))
            assertNull(McpConnector.from(config.url + "?other=1"))
            assertTrue(config.canUseOAuth())
            assertFalse(config.copy(commonOptions = config.commonOptions.copy(
                headers = listOf("authorization" to "manual")
            )).canUseOAuth())
            assertFalse(config.copy(commonOptions = config.commonOptions.copy(enable = false)).canUseOAuth())
            assertFalse(config.copy(url = "http://insecure.example/mcp").canUseOAuth())
        }
    }

    @Test fun pinsOfficialOriginsAndChecksReturnedIssuer() {
        val connector = McpConnector.NOTION
        val meta = McpOAuthDiscoveryClient.AuthorizationServerMetadata(
            issuer = "https://mcp.notion.com", authorizationEndpoint = "https://mcp.notion.com/authorize",
            tokenEndpoint = "https://mcp.notion.com/token")
        connector.verifyBrowserEndpoints(meta)
        assertThrows(IllegalArgumentException::class.java) {
            connector.verifyBrowserEndpoints(meta.copy(tokenEndpoint = "https://mcp.notion.com.example.org/token"))
        }
        val issuer = requireNotNull(meta.issuer)
        requireValidIssuer(issuer, issuer, true)
        requireValidIssuer(null, issuer, false)
        assertThrows(IllegalArgumentException::class.java) { requireValidIssuer(null, issuer, true) }
        assertThrows(IllegalArgumentException::class.java) { requireValidIssuer("https://other.example", issuer, false) }
        assertFalse(isSafeAuthorizationUrl("$issuer/authorize?redirect_uri=other", connector.url))
        assertFalse(isSafeAuthorizationUrl("$issuer/authorize?state=other", connector.url))
    }

    // Official simple-auth example. The browser action is the only platform-specific part replaced here.
    @Test fun browserGrantAndAuthenticatedToolCall() = runBlocking {
        assumeTrue(System.getenv("CHATLLM_LAB") == "1")
        val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
        val browser = McpBrowserOAuth(OAuthHttpClient(http), McpOAuthDiscoveryClient(http))
        val callback = OAuthLoopbackCallbackServer(port = MCP_OAUTH_CALLBACK_PORT)
        val url = "http://localhost:18901/mcp"
        val config = McpServerConfig.StreamableHTTPServer(commonOptions = McpCommonOptions(name = "Lab"), url = url)
        val token = browser.authorize(config, "", callback::openSession) { authorize ->
            val uri = authorize.toHttpUrl()
            assertEquals("S256", uri.queryParameter("code_challenge_method"))
            assertEquals(MCP_OAUTH_REDIRECT_URI, uri.queryParameter("redirect_uri"))
            assertEquals(url, uri.queryParameter("resource"))
            assertEquals("localhost", uri.host)
            val form = http.newCall(Request.Builder().url(uri).build()).execute().use {
                check(it.isSuccessful)
                requireNotNull(Jsoup.parse(it.body.string()).selectFirst("form"))
            }
            val action = form.attr("action")
            require(action == "http://localhost:9000/login/callback")
            val fields = FormBody.Builder()
            for (name in listOf("username", "password", "state")) {
                fields.add(name, requireNotNull(form.selectFirst("input[name=$name]")).attr("value"))
            }
            http.newCall(Request.Builder().url(action).post(fields.build()).build()).execute().use {
                assertEquals(200, it.code)
            }
        }
        assertTrue(token.isAuthorized)
        var session: String? = null
        fun send(message: String): String {
            val request = Request.Builder().url(url)
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer ${token.accessToken}")
                .apply { session?.let { header("Mcp-Session-Id", it) } }
                .post(message.toRequestBody("application/json".toMediaType())).build()
            return http.newCall(request).execute().use {
                check(it.isSuccessful) { "MCP HTTP ${it.code}" }
                it.header("Mcp-Session-Id")?.let { id -> session = id }
                it.body.string()
            }
        }
        assertTrue(send("""{"jsonrpc":"2.0","method":"initialize","id":1,"params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"ChatLLM","version":"1"}}}""").contains("serverInfo"))
        send("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertTrue(send("""{"jsonrpc":"2.0","method":"tools/list","id":2}""").contains("get_time"))
        assertTrue(send("""{"jsonrpc":"2.0","method":"tools/call","id":3,"params":{"name":"get_time","arguments":{}}}""").contains("current_time"))
    }
}
