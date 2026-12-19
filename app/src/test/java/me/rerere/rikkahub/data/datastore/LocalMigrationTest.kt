package me.rerere.rikkahub.data.datastore

import kotlin.uuid.Uuid
import me.rerere.ai.provider.LiteWeights
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.liteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalMigrationTest {
    @Test fun installedModelGainsReasoningWithoutChangingId() {
        val original = LiteWeights.QWEN_SMALL.model().copy(abilities = emptyList())
        val provider = ProviderSetting.OpenAI(id = liteId, models = listOf(original))
        val settings = Settings(providers = listOf(provider)).normalized()
        val model = settings.providers.single { it.id == liteId }.models.single()
        assertEquals(original.id, model.id)
        assertEquals(LiteWeights.QWEN_SMALL.abilities, model.abilities)
    }

    @Test fun normalizationOnlyRetiresReservedLocalIds() {
        val old = listOf("cc16dd8a-5147-44ca-9894-a5f0288bdccb", "c49379e0-591c-4404-82f9-42082041bcb6")
            .map { ProviderSetting.OpenAI(id = Uuid.parse(it), name = "Local") }
        val custom = ProviderSetting.OpenAI(name = "Local", baseUrl = "http://127.0.0.1/v1")
        val lite = ProviderSetting.OpenAI(id = liteId, models = listOf(LiteWeights.QWEN_SMALL.model()))
        val migrated = Settings(providers = old + custom + lite).normalized()
        assertFalse(migrated.providers.any { p -> old.any { it.id == p.id } })
        assertEquals(custom, migrated.providers.single { it.id == custom.id })
        assertEquals(lite, migrated.providers.single { it.id == liteId })
        assertEquals(migrated.providers, migrated.normalized().providers)
    }
}
