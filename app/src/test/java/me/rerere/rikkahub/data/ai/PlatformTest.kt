package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppLanguage
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.hermes.GatewayAuthentication
import me.rerere.rikkahub.data.model.Assistant
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class PlatformTest {
    @Test fun catalogsLoadOnlyRequestedSchema() = runBlocking {
        val description = "long description ".repeat(10000)
        val options = JsonArray((0..9999).map { JsonPrimitive("value$it") })
        val schema = InputSchema.Obj(buildJsonObject {
            putJsonObject("decision") { put("type", "string"); put("enum", options) }
        }, listOf("decision"))
        var reads = 0
        val catalog = (0..50).map { n ->
            Tool("mcp__service__action$n", if (n == 50) description else "action",
                parameters = { reads++; schema }, execute = { emptyList() })
        }
        val discover = discoveryTool(catalog)
        val tools = catalog + discover
        val request = UIMessage.user("Explain an unrelated question")
        assertEquals(listOf(discover), tools.forStep(listOf(request)))
        val input = buildJsonObject { put("query", catalog.last().name) }
        val output = discover.execute(input)
        val turn = UIMessage.assistant("").copy(parts = listOf(
            UIMessagePart.Tool("1", DISCOVER, input.toString(), output)))
        val selected = tools.forStep(listOf(request, turn))
        assertEquals(0, reads)
        assertEquals(2, selected.size)
        assertSame(catalog.last(), selected.last())
        assertEquals(description, selected.last().description)
        assertEquals(schema, selected.last().parameters())
        assertEquals(1, reads)
    }

    @Test fun gatewayTicketSubprotocol() {
        val auth = GatewayAuthentication(OkHttpClient(), "http://127.0.0.1:25476")
        val request = auth.nativeTicket("fixture-123")
        assertEquals("http://127.0.0.1:25476/api/ws", request.url.toString())
        assertEquals("hermes-gateway-v1, hermes-gateway-ticket.fixture-123", request.header("Sec-WebSocket-Protocol"))
        assertNull(request.header("Authorization"))
        assertTrue(runCatching { auth.nativeTicket("x, y") }.isFailure)
        assertTrue(runCatching { GatewayAuthentication(OkHttpClient(), "https://example.org").nativeTicket("x") }.isFailure)
    }

    @Test fun secretsAreRemovedFromActivity() {
        val clean = safeActivityText("""{"oauth":{"access_token":"PRIVATE"},"value":"Bearer PRIVATE","count":5}""")
        assertFalse(clean.contains("PRIVATE"))
        assertEquals(5, Json.parseToJsonElement(clean).jsonObject.getValue("count").jsonPrimitive.int)
    }

    @Test fun collaborationNeedsBothGrantsAndMatchingWorkspace() {
        val first = Assistant(name = "A", collaborate = true)
        val second = Assistant(name = "B", collaborate = true)
        val invalid = listOf(first, second.copy(collaborate = false), second.copy(workspaceId = Uuid.random()))
        assertTrue(collaborators(first, invalid).isEmpty())
        assertEquals(second, collaborators(first, invalid + second).values.single())
    }

    @Test fun agentDenialsApplyToShellAndTools() {
        val agent = Assistant(allowWorkspaceWrite = false, allowMcpCalls = false, allowDocumentSearch = false)
        listOf("workspace_shell", "workspace_install_git", "workspace_write_file", "mcp__demo__run", "search_documents").forEach {
            assertFalse(it, agent.permits(it))
        }
        assertTrue(agent.permits("workspace_read_file"))
    }

    @Test fun identityEndpoints() {
        val origin = "https://example.org/mcp"
        assertTrue(me.rerere.rikkahub.data.ai.mcp.validOAuthEndpoint("https://accounts.example.org/auth", origin))
        for (url in listOf("http://example.org", "https://localhost", "https://user:secret@example.org")) {
            assertFalse(me.rerere.rikkahub.data.ai.mcp.validOAuthEndpoint(url, origin))
        }
    }

    @Test fun languageChoice() {
        assertEquals("es", AppLanguage.resolve("", "es"))
        assertEquals("en", AppLanguage.resolve("", "ja"))
        assertEquals("en", AppLanguage.resolve("en", "es"))
        assertEquals("es", AppLanguage.resolve("es", "en"))
    }

    @Test fun libraryLocationsAndIsolation() {
        val text = "A".repeat(3600)
        val parts = fragments(text).toList()
        assertEquals(listOf(0,1350,2700), parts.map { it.first })
        val assistant = Assistant()
        assertNotEquals(assistant.libraryScope(), assistant.copy(workspaceId = Uuid.random()).libraryScope())
        assertNotEquals(assistant.libraryScope(), assistant.copy(id = Uuid.random()).libraryScope())
    }

    @Test fun packageSourceAndArguments() {
        assertTrue(runCatching { packagePlan("git; echo no") }.isFailure)
        packages.keys.forEach {
            assertTrue(packagePlan(it).contains("AllowUnauthenticated=false"))
            assertTrue(packagePlan(it).endsWith("$it --version"))
        }
    }
}
