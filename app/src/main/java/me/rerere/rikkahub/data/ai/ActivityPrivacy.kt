package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart

private val credential = Regex("(?i)(authorization|cookie|access.?token|refresh.?token|bearer|password|passphrase|api.?key|client.?secret|ticket|private.?key)")
private val valuePattern = Regex("""(?i)(bearer\s+|hermes-gateway-ticket\.|sk-|(?:token|password|ticket|key|secret|authorization|cookie)\s*[:=]\s*)[^\s,;"]+""")
private fun scrub(text: String) = text.replace(valuePattern, "[redacted]")
private fun clean(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.mapValues { (key, v) ->
        if (credential.containsMatchIn(key)) JsonPrimitive("[redacted]") else clean(v)
    })
    is JsonArray -> JsonArray(value.map(::clean))
    is JsonPrimitive -> if (value.isString) JsonPrimitive(scrub(value.content)) else value
}
internal fun safeActivityText(text: String): String {
    if (!credential.containsMatchIn(text) && !valuePattern.containsMatchIn(text)) return text
    val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    return if (parsed == null) scrub(text) else clean(parsed).toString()
}

internal fun UIMessagePart.Tool.displayCopy() = copy(input = safeActivityText(input),
    output = output.map { if (it is UIMessagePart.Text) it.copy(text = safeActivityText(it.text)) else it })
