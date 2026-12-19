package me.rerere.ai.provider

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LiteTest {
    @Test fun catalogAndThinkingModes() {
        val entries = LiteWeights.entries
        assertEquals(9, entries.map { it.id }.toSet().size)
        assertEquals(entries.size, entries.map { it.sha }.toSet().size)
        entries.forEach { entry ->
            assertTrue(entry.sha.matches(Regex("[a-f0-9]{64}")))
            assertTrue(entry.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(entry.url.endsWith(".litertlm"))
            assertEquals(entry.thinking == LiteThinking.ALWAYS, entry.thinks(me.rerere.ai.core.ReasoningLevel.OFF))
            assertEquals(entry.thinking != LiteThinking.NONE, entry.thinks(me.rerere.ai.core.ReasoningLevel.AUTO))
            assertEquals(entry.thinking == LiteThinking.OPTIONAL, ModelAbility.REASONING in entry.model().abilities)
        }
        assertTrue(LiteWeights.QWEN_SMALL.file(File(".")).name.startsWith("qwen3-"))
    }

    @Test fun onlyExactArtifactCanBeCommitted() {
        val dir = Files.createTempDirectory("lite").toFile()
        val target = File(dir, "test.litertlm")
        val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        try {
            for (bad in listOf("ab", "abd", "abcd")) {
                assertTrue(runCatching { verifiedCopy(bad.byteInputStream(), target, 3, sha) {} }.isFailure)
                assertTrue(dir.listFiles()!!.isEmpty())
            }
            verifiedCopy("abc".byteInputStream(), target, 3, sha) { assertEquals(100, it) }
            assertEquals("abc", target.readText())
        } finally {
            target.delete()
            dir.delete()
        }
    }
}
