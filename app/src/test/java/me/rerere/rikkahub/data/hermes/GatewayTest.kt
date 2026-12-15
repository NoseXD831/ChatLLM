package me.rerere.rikkahub.data.hermes

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.*
import org.junit.Test

class GatewayTest {
    private fun response(text: String) = MockResponse.Builder().body(text).build()

    private fun socket() = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"method":"event","params":{"type":"gateway.ready"}}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val req = Json.parseToJsonElement(text).jsonObject
            val result = when (req.str("method")) {
                "session.list" -> """{"sessions":[{"id":"saved","title":"Test"}]}"""
                "session.create" -> """{"session_id":"live","stored_session_id":"saved","messages":[]}"""
                "session.resume" -> """{"session_id":"resumed","messages":[{"role":"user","text":"Hi"}]}"""
                "tools.list" -> """{"toolsets":[{"name":"notes","enabled":true,"tool_count":1}]}"""
                "prompt.submit" -> """{"status":"ok"}"""
                else -> return
            }
            webSocket.send("""{"jsonrpc":"2.0","id":${req["id"]},"result":$result}""")
            if (req.str("method") == "prompt.submit") {
                for (word in listOf("Hel", "lo")) {
                    webSocket.send("""{"method":"event","params":{"type":"message.delta","session_id":"live","payload":{"text":"$word"}}}""")
                }
                webSocket.send("""{"method":"event","params":{"type":"message.done","session_id":"live"}}""")
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }).build()

    @Test fun localLifecycle() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(response("""{"auth_required":false}"""))
            server.enqueue(response("""<script>window.__HERMES_SESSION_TOKEN__="local";</script>"""))
            server.enqueue(socket())
            runBlocking {
                val gateway = HermesGatewayClient(this)
                try {
                    withTimeout(10000) {
                        gateway.connect(server.url("/").toString(), "")
                        assertEquals("saved", gateway.state.first { it.online }.sessions.single().id)
                        gateway.open()
                        gateway.state.first { it.session == "live" && !it.busy }
                        gateway.submit("Hi")
                        gateway.state.first { it.answer == "Hello" && !it.streaming && !it.busy }
                        gateway.open("saved")
                        gateway.state.first { it.history.contains("Hi") && it.session == "resumed" && !it.busy }
                        gateway.tools()
                        gateway.state.first { it.tools.singleOrNull()?.contains("notes") == true }
                    }
                } finally { gateway.close() }
                assertFalse(gateway.state.value.online)
            }
            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            assertEquals("/", server.takeRequest().url.encodedPath)
            assertEquals("local", server.takeRequest().url.queryParameter("token"))
        }
    }

    @Test fun newTicketPerDial() {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { attempt ->
                server.enqueue(response("""{"auth_required":true}"""))
                server.enqueue(response("""{"ticket":"once$attempt"}"""))
                server.enqueue(socket())
                GatewayConnection().use { client ->
                    runBlocking { client.connect(server.url("/").toString(), "access") }
                }
                assertNull(server.takeRequest().headers["Authorization"])
                val post = server.takeRequest()
                assertEquals("/api/auth/ws-ticket", post.url.encodedPath)
                assertEquals("Bearer access", post.headers["Authorization"])
                assertEquals("once$attempt", server.takeRequest().url.queryParameter("ticket"))
            }
        }
    }

    @Test fun rejectExpiredAndCleartextRemote() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(401).build())
            val error = runCatching {
                GatewayConnection().use { runBlocking { it.connect(server.url("/").toString(), "private") } }
            }.exceptionOrNull()
            assertTrue(error is GatewayError && !error.message.orEmpty().contains("private"))
        }
        assertTrue(runCatching { GatewayAuthentication(okhttp3.OkHttpClient(), "http://example.org") }.isFailure)
    }

    @Test fun passwordCookieIsScopedToOneConnection() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(response("""{"auth_required":true}"""))
            server.enqueue(MockResponse.Builder().addHeader("Set-Cookie", "login=one; Path=/; HttpOnly")
                .body("""{"ok":true}""").build())
            server.enqueue(response("""{"ticket":"single"}"""))
            server.enqueue(socket())
            GatewayConnection().use { client ->
                runBlocking { client.connect(server.url("/").toString(), "example", "user") }
            }
            server.takeRequest()
            assertEquals("/auth/password-login", server.takeRequest().url.encodedPath)
            val mint = server.takeRequest()
            assertEquals("login=one", mint.headers["Cookie"])
            assertNull(mint.headers["Authorization"])
            assertEquals("single", server.takeRequest().url.queryParameter("ticket"))
            server.enqueue(MockResponse.Builder().code(401).build())
            GatewayConnection().use { next ->
                runCatching { runBlocking { next.connect(server.url("/").toString(), "") } }
            }
            assertNull(server.takeRequest().headers["Cookie"])
        }
    }

    @Test fun sessionsAreIsolated() {
        val state = GatewayState(session = "a")
        val event = Json.parseToJsonElement("""{"type":"message.delta","session_id":"b","payload":{"text":"secret"}}""").jsonObject
        assertEquals(state, handleGatewayEvent(state, event))
    }
}
