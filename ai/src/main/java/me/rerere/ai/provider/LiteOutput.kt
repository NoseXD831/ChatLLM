package me.rerere.ai.provider

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.StreamChunk

internal class MissingLiteAnswer(val invalidCall: Boolean = false) : IllegalStateException("No final answer")

// R1's template can supply the opening tag before the first generated token.
internal class LiteOutput(
    private val id: String,
    private var implicit: Boolean,
    private val tools: List<Tool>,
    private val emit: suspend (StreamChunk) -> Unit,
) {
    var previous: List<Pair<String, JsonElement>> = emptyList()
    private val loop = LoopGuard()
    private val numbered = NumberedLoop()
    private var reasoning = false
    private var text = false
    private var inside = implicit
    private var pending = ""
    private val candidate = StringBuilder()

    private var tail = ""
    private var tailChannel = false
    var stopped = false
        private set

    suspend fun accept(delta: String, channel: Boolean) {
        if (stopped) return
        if (tail.isNotEmpty() && tailChannel != channel) {
            consume(tail, tailChannel)
            tail = ""
        }
        tailChannel = channel
        val value = tail + delta
        val boundary = value.indexOf(END)
        val keep = if (boundary >= 0) 0 else (1 until END.length).lastOrNull {
            value.endsWith(END.take(it))
        } ?: 0
        tail = value.takeLast(keep)
        stopped = boundary >= 0
        val clean = if (stopped) value.take(boundary) else value.dropLast(keep)
        if (clean.isNotEmpty()) consume(clean, channel)
    }

    private suspend fun consume(delta: String, channel: Boolean) {
        if (channel) {
            if (implicit) inside = false
            implicit = false
            thought(delta)
            return
        }
        if (text) {
            if (loop.repeats(delta)) {
                stopped = true
                return
            }
            emitText(delta)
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
                val rawObject = start.startsWith("{")
                if (!rawObject && !OPEN.startsWith(start) && !start.startsWith(OPEN)) flushText()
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

    private suspend fun emitText(delta: String, end: Boolean = false) {
        val visible = numbered.append(delta, end)
        if (visible.isNotEmpty()) emit(StreamChunk.TextDelta(id, visible))
        if (numbered.stopped) stopped = true
    }

    private suspend fun flushText() {
        endThought()
        if (!text) emit(StreamChunk.TextStart(id))
        text = true
        emitText(candidate.toString().trimStart())
        candidate.clear()
    }

    suspend fun finish(): Boolean {
        if (tail.isNotEmpty()) consume(tail, tailChannel)
        if (!inside) candidate.append(pending)
        endThought()
        val call = parse(candidate.toString().trim())
        if (call != null) {
            if (previous.any { it.first == call.first && it.second == call.second }) {
                throw MissingLiteAnswer(invalidCall = true)
            }
            emit(StreamChunk.ToolCallStart(id, call.first))
            emit(StreamChunk.ToolCallDelta(id, inputDelta = call.second.toString()))
            emit(StreamChunk.ToolCallEnd(id))
            return true
        }
        val raw = candidate.toString().trimStart()
        if (raw.startsWith(OPEN) || (raw.startsWith("{") &&
                raw.contains("\"name\"") && raw.contains("\"arguments\""))) {
            throw MissingLiteAnswer(invalidCall = true)
        }
        if (candidate.isNotBlank()) flushText()
        if (text) {
            emitText("", end = true)
            emit(StreamChunk.TextEnd(id))
        }
        if (!text) throw MissingLiteAnswer()
        return false
    }

    private fun parse(value: String): Pair<String, JsonObject>? {
        // Only complete calls from the final response are eligible for approval.
        val payload = when {
            value.startsWith(OPEN) && value.endsWith(CLOSE) -> value.removePrefix(OPEN).removeSuffix(CLOSE)
            value.startsWith("{") && value.endsWith("}") -> value
            else -> return null
        }
        val obj = runCatching {
            Json.parseToJsonElement(payload).jsonObject
        }.getOrNull() ?: return null
        if (obj.keys != setOf("name", "arguments")) return null
        val tool = tools.singleOrNull { JsonPrimitive(it.name) == obj["name"] } ?: return null
        val args = obj["arguments"] as? JsonObject ?: return null
        val schema = tool.parameters() as? InputSchema.Obj ?: return null
        if (!args.keys.containsAll(schema.required.orEmpty()) || !schema.properties.keys.containsAll(args.keys)) return null
        if (tool.name.startsWith("mcp__") || tool.name == "discover_mcp" || tool.name == "memory_read") {
            if (!args.all { (key, value) -> fits(value, schema.properties[key] as? JsonObject) }) return null
            return tool.name to args
        }
        if (tool.name == "memory_write" && args["if_version"] != JsonPrimitive("new")) return null
        if (args.any { (key, v) -> v !is JsonPrimitive || !v.isString || v.content.isBlank() ||
                schema.properties[key]?.jsonObject?.get("type") != JsonPrimitive("string") }) return null
        // The approval dialog must show the exact command PRoot will run.
        if (tool.prootShell && tool.name == "workspace_shell") {
            val command = args["command"]?.jsonPrimitive?.content ?: return null
            val prepared = prepareProotApt(command)
            if (prepared != command) {
                return tool.name to JsonObject(args + ("command" to JsonPrimitive(prepared)))
            }
        }
        return tool.name to args
    }

    private companion object {
        const val END = "<|endoftext|>"
        const val OPEN = "<tool_call>"
        const val CLOSE = "</tool_call>"
    }
}

private fun fits(value: JsonElement, schema: JsonObject?): Boolean {
    if (schema == null || value == JsonNull) return false
    val allowed = schema["enum"] as? JsonArray
    if (allowed != null && value !in allowed) return false
    val scalar = value as? JsonPrimitive
    return when ((schema["type"] as? JsonPrimitive)?.content) {
        "string" -> scalar?.isString == true
        "integer" -> scalar != null && !scalar.isString && scalar.longOrNull != null
        "number" -> scalar != null && !scalar.isString && scalar.doubleOrNull?.isFinite() == true
        "boolean" -> scalar != null && !scalar.isString && scalar.booleanOrNull != null
        "array" -> value is JsonArray && value.all { fits(it, schema["items"] as? JsonObject) }
        "object" -> {
            val fields = schema["properties"] as? JsonObject ?: return false
            value is JsonObject && value.all { fits(it.value, fields[it.key] as? JsonObject) } &&
                (schema["required"] as? JsonArray).orEmpty().all { (it as? JsonPrimitive)?.content in value.keys }
        }
        else -> false
    }
}
