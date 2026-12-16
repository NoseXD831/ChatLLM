package me.rerere.rikkahub

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

internal object AppLanguage {
    fun choice(context: Context) = context.getSharedPreferences("language", 0).getString("choice", "").orEmpty()
    fun resolve(choice: String, system: String) = if (choice.ifBlank { system } == "es") "es" else "en"
    fun wrap(context: Context): Context {
        val language = resolve(choice(context), Resources.getSystem().configuration.locales[0].language)
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(language))
        return context.createConfigurationContext(config)
    }
    fun select(context: Context, value: String) {
        require(value in setOf("", "es", "en"))
        context.getSharedPreferences("language", 0).edit().putString("choice", value).apply()
    }
}
