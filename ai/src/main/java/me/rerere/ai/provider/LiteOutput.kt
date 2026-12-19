package me.rerere.ai.provider

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.StreamChunk

// R1's template can supply the opening tag before the first generated token.
internal class LiteOutput(
    private val id: String,
    private var implicit: Boolean,
    private val tools: List<Tool>,
    private val emit: suspend (StreamChunk) -> Unit,
) {
    private var reasoning = false
    private var text = false
    private var inside = implicit
    private var pending = ""
    private val candidate = StringBuilder()

    suspend fun accept(delta: String, channel: Boolean) {
        if (channel) {
            if (implicit) inside = false
            implicit = false
            thought(delta)
            return
        }
        if (text) {
            emit(StreamChunk.TextDelta(id, delta))
            return
        }
        pending += delta
        while (pending.isNotEmpty()) {
            val tag = listOf("<think>", "</think>").firstOrNull { pending.startsWith(it) }
            if (tag != null) {
                inside = tag == "<think>"
                implicit = false
                pending = pending.drop(tag.length)
                continue
            }
            if ("<think>".startsWith(pending) || "</think>".startsWith(pending)) return
            if (inside) {
                val count = pending.indexOf('<', 1).takeIf { it >= 0 } ?: pending.length
                thought(pending.take(count))
                pending = pending.drop(count)
            } else {
                val part = pending
                pending = ""
                if (candidate.isEmpty() && part.isBlank()) return
                candidate.append(part)
                val start = candidate.toString().trimStart()
                if (tools.isEmpty() || !(OPEN.startsWith(start) || start.startsWith(OPEN))) flushText()
            }
        }
    }

    private suspend fun thought(value: String) {
        if (!reasoning) emit(StreamChunk.ReasoningStart(id))
        reasoning = true
        emit(StreamChunk.ReasoningDelta(id, value))
    }

    private suspend fun endThought() {
        if (reasoning) emit(StreamChunk.ReasoningEnd(id))
        reasoning = false
    }

    private suspend fun flushText() {
        endThought()
        if (!text) emit(StreamChunk.TextStart(id))
        text = true
        emit(StreamChunk.TextDelta(id, candidate.toString().trimStart()))
        candidate.clear()
    }

    suspend fun finish(): Boolean {
        if (!inside) candidate.append(pending)
        endThought()
        val call = parse(candidate.toString().trim())
        if (call != null) {
            emit(StreamChunk.ToolCallStart(id, call.first))
            emit(StreamChunk.ToolCallDelta(id, inputDelta = call.second.toString()))
            emit(StreamChunk.ToolCallEnd(id))
            return true
        }
        if (candidate.isNotBlank()) flushText()
        if (text) emit(StreamChunk.TextEnd(id))
        check(text) { "No final answer. Check the output token limit." }
        return false
    }

    private fun parse(value: String): Pair<String, JsonObject>? {
        if (!value.startsWith(OPEN) || !value.endsWith(CLOSE)) return null
        val obj = runCatching {
            Json.parseToJsonElement(value.removePrefix(OPEN).removeSuffix(CLOSE)).jsonObject
        }.getOrNull() ?: return null
        if (obj.keys != setOf("name", "arguments")) return null
        val tool = tools.singleOrNull { JsonPrimitive(it.name) == obj["name"] } ?: return null
        val args = obj["arguments"] as? JsonObject ?: return null
        val schema = tool.parameters() as? InputSchema.Obj ?: return null
        if (!args.keys.containsAll(schema.required.orEmpty()) || !schema.properties.keys.containsAll(args.keys)) return null
        if (args.any { (key, v) -> v !is JsonPrimitive || !v.isString || v.content.isBlank() ||
                schema.properties[key]?.jsonObject?.get("type") != JsonPrimitive("string") }) return null
        return tool.name to args
    }

    private companion object {
        const val OPEN = "<tool_call>"
        const val CLOSE = "</tool_call>"
    }
}
