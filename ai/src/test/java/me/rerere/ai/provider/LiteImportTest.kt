package me.rerere.ai.provider

import java.nio.file.Files
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiteImportTest {
    private val sample = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN)
        .put("LITERTLM".toByteArray()).putLong(24, 48L).array()

    @Test fun rejectBeforePublishing() = runBlocking {
        val dir = Files.createTempDirectory("import").toFile()
        try {
            var probes = 0
            for (data in listOf(ByteArray(80), sample.copyOf(40), sample)) {
                val result = runCatching {
                    importWeight(dir, "test.litertlm", data.inputStream(), {}) { _, _ ->
                        probes++
                        error("unsupported")
                    }
                }
                assertTrue(result.isFailure)
                assertTrue(dir.listFiles()!!.isEmpty())
            }
            assertEquals(1, probes)
        } finally { dir.deleteRecursively() }
    }

    @Test fun customIndexSurvivesReloadAndDeduplicates() = runBlocking {
        val dir = Files.createTempDirectory("import").toFile()
        try {
            val first = importWeight(dir, "test.litertlm", sample.inputStream(), {}) { _, _ -> }
            val second = importWeight(dir, "again.litertlm", sample.inputStream(), {}) { _, _ -> fail() }
            assertEquals(first, second)
            assertEquals(first, importedWeights(dir).single())
            assertEquals("test", first.label)
            assertEquals(1, LiteWeights.all(dir).count { it.custom })
        } finally { dir.deleteRecursively() }
    }
}
