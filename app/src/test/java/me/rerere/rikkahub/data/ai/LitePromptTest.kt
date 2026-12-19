package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class LitePromptTest {
    @Test fun spanishGuideSetsLanguageAndLimits() {
        val guide = liteReplyGuide(true)
        assertTrue(guide.contains("en español"))
        assertTrue(guide.contains("No tienes acceso a archivos, terminal"))
    }

    @Test fun englishGuideSetsLanguageAndLimits() {
        val guide = liteReplyGuide(false)
        assertTrue(guide.contains("in English"))
        assertTrue(guide.contains("no access to files"))
    }
}
