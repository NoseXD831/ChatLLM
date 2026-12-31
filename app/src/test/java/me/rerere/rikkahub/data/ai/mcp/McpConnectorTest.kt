package me.rerere.rikkahub.data.ai.mcp

import java.net.Proxy
import kotlinx.coroutines.runBlocking
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class McpConnectorTest {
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
