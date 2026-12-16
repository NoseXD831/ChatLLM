package me.rerere.search

import java.net.InetAddress
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PublicPageTest {
    @Test fun restrictNonPublic() {
        listOf("127.0.0.1","::1","10.0.0.1","172.18.0.2","192.168.0.1","169.254.169.254",
            "100.64.0.1","fc00::1","::ffff:127.0.0.1","0.0.0.0").forEach {
            assertFalse(it, publicAddress(InetAddress.getByName(it)))
        }
        assertTrue(publicAddress(InetAddress.getByName("1.1.1.1")))
    }

    @Test fun optionalDatesAndEngines() {
        val results = Json.decodeFromString<SearXNGService.SearXNGResponse>(
            """{"results":[{"title":"Title","url":"https://example.com","engines":["a","b"],"publishedDate":"2025-01-02"}]}""")
        assertEquals(2, results.results.single().engines.size)
        assertEquals("2025-01-02", results.results.single().publishedDate)
    }
}
