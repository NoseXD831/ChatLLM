package me.rerere.ai.provider

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LiteTest {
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
