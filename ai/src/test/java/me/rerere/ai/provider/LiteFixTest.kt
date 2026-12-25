package me.rerere.ai.provider

import com.google.ai.edge.litertlm.Content
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LiteFixTest {
    @Test fun changingIndicesCannotHideRepetition() {
        val row = "3.141592653589793"
        val input = (1..10).joinToString("\n") { "$it. $row" }
        for (size in listOf(1, 6, input.length)) {
            val guard = NumberedLoop()
            val visible = input.chunked(size).joinToString("") { guard.append(it) }
            assertTrue(guard.stopped)
            assertEquals("1. $row\n2. $row\n", visible)
        }
        val different = "1. $row\n2. $row\n3. $row and more"
        val guard = NumberedLoop()
        assertEquals(different, guard.append(different) + guard.append("", end = true))
        assertFalse(guard.stopped)
    }

    @Test fun piCountsDigitsAndDecimalsSeparately() {
        assertEquals("3.141592653589793238462643383279502884197", precisePi("Dime los 40 primeros números de π"))
        assertEquals("3.1415926535897932384626433832795028841971", precisePi("Dame los primeros 40 decimales de pi."))
        assertEquals("3.1415", precisePi("the first 5 digits of pi"))
        assertEquals("3.1415", precisePi("¿Cuáles son las primeras 5 cifras del número pi?"))
        assertEquals("3", precisePi("1 cifra de π"))
        assertEquals("3.1", precisePi("1 decimal de π"))
        assertEquals(1002, precisePi("1000 decimales de π")!!.length)
        assertNull(precisePi("Escribe los 40 decimales de pi en un archivo"))
        assertNull(precisePi("¿Por qué hay 40 cifras de pi?"))
        assertNull(precisePi("1001 decimales de π"))
    }

    @Test fun visualModelsAdvertiseImageInputOnly() {
        val vision = LiteWeights.entries.filter { Modality.IMAGE in it.model().inputModalities }
        assertEquals(listOf(LiteWeights.GEMMA_4), vision)
        assertEquals(listOf(Modality.TEXT), vision.single().model().outputModalities)
        val imported = LiteWeights.QWEN_SMALL.copy(repo = "", vision = true)
        assertTrue(Modality.IMAGE in imported.model().inputModalities)
        assertFalse(Modality.IMAGE in imported.copy(vision = false).model().inputModalities)
    }

    @Test fun imagePrecedesTextInNativeMessage() {
        org.junit.Assume.assumeTrue("LiteRT-LM 0.21 uses class version 69 on the JVM", System.getProperty("java.class.version").toDouble() >= 69)
        val contents = liteContents("¿Qué ves?", byteArrayOf(1, 2, 3)).contents
        assertEquals(2, contents.size)
        assertTrue(contents.first() is Content.ImageBytes)
        assertEquals(Content.Text("¿Qué ves?"), contents.last())
        assertEquals(listOf(Content.Text("hola")), liteContents("hola", null).contents)
    }

    @Test fun onlyManagedFilesAreAccepted() {
        val dir = Files.createTempDirectory("images").toFile()
        try {
            val uploads = File(dir, "upload").apply { mkdir() }
            val file = File(uploads, "foto de prueba.jpg").apply { writeText("data") }
            val other = File(dir, "secret").apply { writeText("data") }
            assertEquals(file.canonicalFile, imageFile(uploads, file.toURI().toASCIIString()))
            val link = Files.createSymbolicLink(File(uploads, "link").toPath(), other.toPath())
            for (url in listOf("https://example.com/", "content://private/x", "data:image/png;base64,AAAA",
                other.toURI().toString(), link.toUri().toString(), uploads.toURI().toString() + "../secret")) {
                assertThrows(IllegalArgumentException::class.java) { imageFile(uploads, url) }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun imageReservesContextAndBoundsDecodedSize() {
        assertEquals(4, imageSample(4000, 3000))
        assertEquals(1, imageSample(1000, 500))
        assertThrows(IllegalArgumentException::class.java) { imageSample(50000, 50000) }
        val window = localWindow("", "test", emptyList(), 3500, true, 800)
        assertTrue(window.output < 3100)
        assertThrows(IllegalArgumentException::class.java) { localWindow("", "a", emptyList(), 512, true, 4096) }
    }

    @Test fun gemmaCpuKeepsReserveWithoutCountingAllMappedPages() {
        val gemma = LiteWeights.GEMMA_4
        val text = requiredRam(gemma, 0, false, false)
        assertTrue(text >= 2048 * MIB)
        assertTrue(text < gemma.bytes)
        assertTrue(requiredRam(gemma, 0, false, true) > text)
        assertTrue(requiredRam(gemma, 0, true, false) > text)
        assertTrue(requiredRam(gemma, 1500 * MIB, false, false) > text)
        assertEquals(LiteWeights.QWEN_4B.bytes + 1024 * MIB, requiredRam(LiteWeights.QWEN_4B, 0, false, false))
        assertTrue(memoryNotice(1000 * MIB, text, true).contains("1000 MiB"))
    }
}
