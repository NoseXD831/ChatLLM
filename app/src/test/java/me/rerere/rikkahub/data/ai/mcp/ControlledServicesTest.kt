package me.rerere.rikkahub.data.ai.mcp

import java.net.Proxy
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import me.rerere.search.SearXNGService
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Opt-in only. MCP Python SDK v1.29 simple-auth, and SearXNG with local documentation engines.
class ControlledServicesTest {
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()

    @Test fun searxng() = runBlocking {
        assumeTrue(System.getenv("CHATLLM_LAB") == "1")
        me.rerere.search.SearchService.init(http)
        val options = SearchServiceOptions.SearXNGOptions(url = "http://127.0.0.1:18888/search")
        val result = SearXNGService.search(buildJsonObject { put("query", "SearXNG") },
            SearchCommonOptions(), options).getOrThrow()
        val item = result.items.first { it.url == "https://docs.searxng.org/dev/search_api.html" }
        assertTrue(item.engines.contains("docs"))
        assertTrue(item.title.contains("SearXNG"))
        assertTrue(item.text.isNotBlank())
    }

    @Test fun strictResourceAndRealPkce() = runBlocking { authorize(false) }

    @Test fun rejectsWrongVerifier() = runBlocking { authorize(true) }

    private suspend fun authorize(wrongVerifier: Boolean) {
        assumeTrue(System.getenv("CHATLLM_LAB") == "1")
        val resource = "http://localhost:18901/mcp"
        val discovery = McpOAuthDiscoveryClient(http)
        val protected = discovery.discoverProtectedResource(resource)
        val issuer = protected.authorizationServers.single()
        check(issuer == "http://localhost:9000/")
        val metadata = discovery.discoverAuthorizationServer(issuer)
        check(metadata.codeChallengeMethodsSupported?.contains("S256") == true)
        val oauth = OAuthHttpClient(http)
        val state = oauth.generateState()
        val callback = OAuthLoopbackCallbackServer().openSession(state)
        try {
            val scope = protected.scopesSupported!!.single()
            val registration = oauth.registerClient(metadata.registrationEndpoint!!,
                OAuthHttpClient.ClientRegistrationRequest("ChatLLM", listOf(callback.redirectUri), tokenEndpointAuthMethod = metadata.registrationAuthMethod(), scope = scope))
            val pkce = oauth.generatePkce()
            val url = oauth.buildAuthorizationUrl(OAuthHttpClient.AuthorizationRequest(
                metadata.authorizationEndpoint!!, registration.clientId, callback.redirectUri,
                pkce, state, scope, listOf(resource)))
            val form = http.newCall(Request.Builder().url(url.toString()).build()).execute().use {
                check(it.isSuccessful) { "Authorization HTTP ${it.code}" }
                Jsoup.parse(it.body.string()).selectFirst("form") ?: error("Demo form unavailable")
            }
            val target = form.attr("action")
            require(target == issuer + "login/callback")
            val body = FormBody.Builder()
            for (name in listOf("username","password","state")) {
                val field = requireNotNull(form.selectFirst("input[name=$name]"))
                body.add(name, field.attr("value"))
            }
            http.newCall(Request.Builder().url(target).post(body.build()).build()).execute().use {
                check(it.isSuccessful) { "Callback HTTP ${it.code}" }
            }
            val reply = callback.awaitCallback(10.seconds) ?: error("No callback")
            val exchange = OAuthHttpClient.AuthorizationCodeTokenRequest(
                metadata.tokenEndpoint!!, registration.clientId, registration.clientSecret,
                requireNotNull(reply.code), if (wrongVerifier) oauth.generatePkce().verifier else pkce.verifier,
                callback.redirectUri, listOf(resource))
            if (wrongVerifier) {
                val failure = runCatching { oauth.exchangeAuthorizationCode(exchange) }.exceptionOrNull()
                check(failure is java.io.IOException && failure.message == "OAuth HTTP 400")
                return
            }
            val token = oauth.exchangeAuthorizationCode(exchange)
            check(token.accessToken.isNotBlank())
            val init = """{"jsonrpc":"2.0","method":"initialize","id":1,"params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"ChatLLM","version":"1"}}}"""
            val req = Request.Builder().url(resource).header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer ${token.accessToken}")
                .post(init.toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use {
                check(it.isSuccessful) { "Protected resource HTTP ${it.code}" }
                assertTrue(it.body.string().contains("serverInfo"))
            }
        } finally { callback.close() }
    }
}
