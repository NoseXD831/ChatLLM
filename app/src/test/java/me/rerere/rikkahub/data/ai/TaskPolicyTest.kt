package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.oauth.OAuthHttpClient
import me.rerere.rikkahub.data.ai.mcp.*
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TaskPermission
import me.rerere.rikkahub.service.shouldNotifyCompletion
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class TaskPolicyTest {
    @Test fun permissionsAreIndependentAndPersistent() {
        val chat = Assistant(taskPermission = TaskPermission.NONE)
        val ask = chat.copy(taskPermission = TaskPermission.ASK)
        val auto = chat.copy(taskPermission = TaskPermission.ALL)
        for (name in listOf("workspace_shell", "mcp__git__list", "search_web", "workspace_read_file", "search_documents")) {
            assertFalse(chat.permits(name))
            assertTrue(ask.requiresReview(name, false) { false })
            assertFalse(auto.requiresReview(name, false) { true })
            assertTrue(auto.requiresReview(name, true) { false })
        }
        assertTrue(auto.requiresReview("ask_user", false) { false })
        assertFalse(auto.copy(allowWorkspaceShell = false).permits("workspace_shell"))
        assertFalse(auto.copy(allowMcpCalls = false).permits("mcp__git__list"))
        assertEquals(TaskPermission.ALL, Json.decodeFromString<Assistant>(Json.encodeToString(auto)).taskPermission)
        assertTrue(Assistant(confirmExternalTools = false).requiresReview("workspace_shell", false) { false })
    }

    @Test fun completionOnly() {
        assertTrue(shouldNotifyCompletion(AgentFinishReason.Completed, true))
        assertFalse(shouldNotifyCompletion(AgentFinishReason.Completed, false))
        assertFalse(shouldNotifyCompletion(null, true))
        assertFalse(shouldNotifyCompletion(AgentFinishReason.Paused, true))
        assertFalse(shouldNotifyCompletion(AgentFinishReason.StepLimitReached, true))
        assertFalse(shouldNotifyCompletion(AgentFinishReason.AwaitingApproval(setOf("1")), true))
    }

    @Test fun pinnedGitHubMetadata() {
        val meta = McpOAuthDiscoveryClient.AuthorizationServerMetadata(
            issuer = GITHUB_ISSUER, deviceEndpoint = "https://github.com/login/device/code",
            tokenEndpoint = "https://github.com/login/oauth/access_token")
        assertTrue(verifiedGitHubEndpoints(meta))
        assertFalse(verifiedGitHubEndpoints(meta.copy(tokenEndpoint = "https://example.org/token")))
        assertFalse(isGitHubMcp("https://api.githubcopilot.com.example.org/mcp/"))
        assertTrue(isGitHubMcp("https://api.githubcopilot.com/mcp/"))
    }

    @Test fun devicePendingHttp200() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body("""{"error":"authorization_pending"}""").build())
            server.enqueue(MockResponse.Builder().body("""{"access_token":"test-only","token_type":"bearer"}""").build())
            server.start()
            val token = OAuthHttpClient(OkHttpClient()).awaitDeviceToken(
                OAuthHttpClient.DeviceTokenRequest(server.url("/token").toString(), "client", "test"),
                OAuthHttpClient.DeviceAuthorization("test", "CODE", GITHUB_VERIFY, interval = 1))
            assertEquals("test-only", token.accessToken)
            assertEquals(2, server.requestCount)
        }
    }
}
